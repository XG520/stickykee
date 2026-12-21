#!/usr/bin/env python3
"""Sleep-EDF 公开数据集验证脚本。

流程：
1. 从 PhysioNet 下载 Sleep-EDF Cassette 的 Hypnogram.edf 标注子集（带缓存）。
2. 解析 EDF+ TAL 注释，将 R&K 阶段映射为 AASM 四分类（W→WAKE, 1/2→LIGHT, 3/4→DEEP, R→REM）。
3. 生成 Kotlin 单元测试使用的 fixture。
4. 调用 Gradle 运行 SleepDatasetValidationTest，读取实际算法结果。
5. 输出 docs/sleep/VALIDATION.md 与 validation-results.json。

用法：
    python scripts/sleep/validate_sleep_edf.py            # 下载 + 生成 + 运行测试 + 生成报告
    python scripts/sleep/validate_sleep_edf.py --prepare-only
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import subprocess
import sys
import time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / ".tmp-sleep-edf"
FIXTURE = ROOT / "scripts" / "sleep" / "sleep_edf_validation_fixture.json"
RESULT = ROOT / "app-android" / "app" / "build" / "sleep-validation" / "result.json"
REPORT_MD = ROOT / "docs" / "sleep" / "VALIDATION.md"
REPORT_JSON = ROOT / "docs" / "sleep" / "validation-results.json"
BASE_URL = "https://physionet.org/files/sleep-edfx/1.0.0/sleep-cassette/"
RECORDS = [
    "SC4001EC", "SC4002EC", "SC4012EC", "SC4031EC", "SC4041EC", "SC4042EC",
    "SC4051EC", "SC4052EC", "SC4061EC", "SC4062EC", "SC4071EC", "SC4081EC",
    "SC4091EC", "SC4092EC", "SC4101EC", "SC4102EC", "SC4111EC", "SC4112EC",
    "SC4121EC", "SC4131EC",
]
STAGE_MAP = {
    "W": "WAKE", "1": "LIGHT", "2": "LIGHT", "3": "DEEP", "4": "DEEP",
    "R": "REM", "M": "WAKE",
}
EPOCH_SEC = 30


def download(name: str) -> Path:
    CACHE.mkdir(parents=True, exist_ok=True)
    dest = CACHE / f"{name}-Hypnogram.edf"
    if dest.exists() and dest.stat().st_size > 512:
        return dest
    url = BASE_URL + dest.name
    last_err = None
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "stickykee-sleep-validator/1.0"})
            with urllib.request.urlopen(req, timeout=60) as resp:
                data = resp.read()
            dest.write_bytes(data)
            return dest
        except Exception as err:  # noqa: BLE001
            last_err = err
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"下载失败 {url}: {last_err}")


def parse_edf_annotations(path: Path) -> tuple[dt.datetime, list[tuple[float, float, str]]]:
    data = path.read_bytes()
    if len(data) < 256:
        raise ValueError(f"EDF 头过短: {path}")
    header_bytes = int(data[184:192].decode("ascii").strip())
    num_records = int(data[236:244].decode("ascii").strip())
    record_duration = float(data[244:252].decode("ascii").strip() or "1")
    nsig = int(data[252:256].decode("ascii").strip())
    date_s = data[168:176].decode("ascii").strip()
    time_s = data[176:184].decode("ascii").strip()
    day, month, year = date_s.split(".")
    y = int(year)
    y = 1900 + y if y >= 85 else 2000 + y
    hh, mm, ss = (int(x) for x in time_s.split("."))
    start = dt.datetime(y, int(month), int(day), hh, mm, ss, tzinfo=dt.timezone.utc)

    sig_info = []
    pos = 256
    for _ in range(nsig):
        sh = data[pos:pos + 256]
        label = sh[0:16].decode("ascii", errors="replace").strip()
        n_samples = int(sh[216:224].decode("ascii").strip() or "0")
        sig_info.append((label, n_samples))
        pos += 256

    record_size = sum(n * 2 for _, n in sig_info)
    if num_records <= 0:
        num_records = (len(data) - header_bytes) // max(1, record_size)

    ann_idx = next((i for i, (label, _) in enumerate(sig_info) if "Annotation" in label), None)
    if ann_idx is None:
        raise ValueError(f"没有 EDF Annotations 通道: {path}")
    ann_offset = sum(sig_info[i][1] * 2 for i in range(ann_idx))
    ann_samples = sig_info[ann_idx][1]

    annotations: list[tuple[float, float, str]] = []
    for rec in range(num_records):
        base = header_bytes + rec * record_size + ann_offset
        chunk = data[base:base + ann_samples * 2]
        i = 0
        n = len(chunk)
        while i < n:
            while i < n and chunk[i] == 0:
                i += 1
            if i >= n:
                break
            try:
                end = chunk.index(0x15, i)
            except ValueError:
                break
            onset_s = chunk[i:end].decode("ascii", errors="ignore").strip().lstrip("+")
            i = end + 1
            try:
                end = chunk.index(0x14, i)
            except ValueError:
                break
            dur_s = chunk[i:end].decode("ascii", errors="ignore").strip()
            i = end + 1
            texts = []
            while i < n and chunk[i] != 0:
                try:
                    end = chunk.index(0x14, i)
                except ValueError:
                    end = n
                text = chunk[i:end].decode("ascii", errors="ignore").strip()
                if text:
                    texts.append(text)
                i = end + 1
            try:
                onset = float(onset_s) if onset_s else 0.0
                duration = float(dur_s) if dur_s else 0.0
            except ValueError:
                continue
            if duration > 0 and texts:
                annotations.append((onset, duration, texts[0]))
    return start, annotations


def annotations_to_epochs(annotations: list[tuple[float, float, str]]) -> list[str | None]:
    intervals: list[tuple[float, float, str]] = []
    end_max = 0.0
    for onset, duration, text in annotations:
        m = re.match(r"Sleep stage\s+([A-Za-z0-9?]+)", text)
        if not m:
            if text.lower().startswith("movement"):
                stage = "WAKE"
            else:
                continue
        else:
            raw = m.group(1).upper()
            stage = STAGE_MAP.get(raw)
            if stage is None:
                continue
        intervals.append((onset, onset + duration, stage))
        end_max = max(end_max, onset + duration)
    if not intervals:
        raise ValueError("没有可用的睡眠阶段标注")
    intervals.sort()
    count = int((end_max + EPOCH_SEC - 1) // EPOCH_SEC)
    epochs: list[str | None] = [None] * count
    j = 0
    for k in range(count):
        mid = k * EPOCH_SEC + EPOCH_SEC / 2.0
        while j < len(intervals) and intervals[j][1] <= mid:
            j += 1
        if j < len(intervals) and intervals[j][0] <= mid < intervals[j][1]:
            epochs[k] = intervals[j][2]
    return epochs


def epochs_to_runs(epochs: list[str]) -> list[list]:
    runs: list[list] = []
    for i, stage in enumerate(epochs):
        if runs and runs[-1][2] == stage:
            runs[-1][1] += 1
        else:
            runs.append([i, 1, stage])
    return runs


def crop_night(epochs: list[str | None]) -> list[str] | None:
    known = [(i, s) for i, s in enumerate(epochs) if s is not None]
    if len(known) < 60:
        return None
    # 只要求主体片段连续可用；前后各保留最多 20 分钟清醒，模拟手环上床到入睡过程。
    sleep_idx = [i for i, s in known if s != "WAKE"]
    if not sleep_idx:
        return None
    first_sleep = sleep_idx[0]
    last_sleep = sleep_idx[-1]
    start = max(0, first_sleep - 40)
    end = min(len(epochs) - 1, last_sleep + 40)
    seg = epochs[start:end + 1]
    if any(s is None for s in seg):
        # 如果裁剪窗口内有空档，剔掉空档并截取到空档前
        clean = []
        for s in seg:
            if s is None:
                break
            clean.append(s)
        # 从末尾倒推，确保仍包含睡眠末端
        tail = []
        for s in reversed(seg):
            if s is None:
                break
            tail.append(s)
        seg = tail[::-1] if len(tail) > len(clean) else clean
    if len(seg) < 60 or all(s == "WAKE" for s in seg):
        return None
    return [str(s) for s in seg]


def build_fixture() -> dict:
    records = []
    for rid in RECORDS:
        path = download(rid)
        try:
            start, anns = parse_edf_annotations(path)
            epochs = annotations_to_epochs(anns)
            night = crop_night(epochs)
            if night is None:
                print(f"[skip] {rid}: 标注不足或不连续")
                continue
            records.append({
                "id": rid,
                "sourceFile": path.name,
                "sourceStartUtc": start.isoformat(),
                "epochs": len(night),
                "runs": epochs_to_runs(night),
            })
            print(f"[ok] {rid}: epochs={len(night)} runs={len(epochs_to_runs(night))}")
        except Exception as err:  # noqa: BLE001
            print(f"[skip] {rid}: {err}")
    if not records:
        raise RuntimeError("没有可用记录")
    fixture = {
        "dataset": "Sleep-EDF Database Expanded (sleep-cassette) Hypnogram annotations",
        "sourceUrl": BASE_URL,
        "license": "Open Data Commons Attribution License v1.0 (PhysioNet sleep-edfx)",
        "mapping": "R&K W→WAKE, 1/2→LIGHT, 3/4→DEEP, R→REM, M→WAKE; '?' ignored",
        "epochSec": EPOCH_SEC,
        "baseEpochSec": 1700000010,
        "records": records,
    }
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    FIXTURE.write_text(json.dumps(fixture, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"fixture: {FIXTURE} ({FIXTURE.stat().st_size} bytes, {len(records)} records)")
    return fixture


def run_kotlin_validation() -> None:
    if RESULT.exists():
        RESULT.unlink()
    gradlew = ROOT / "app-android" / "gradlew.bat"
    cmd = [
        str(gradlew), ":app:testDebugUnitTest",
        "--tests", "cn.stickykee.nativeapp.SleepDatasetValidationTest",
        "--console=plain", "--rerun-tasks",
    ]
    print("运行:", " ".join(cmd))
    proc = subprocess.run(cmd, cwd=ROOT / "app-android", text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        raise SystemExit(proc.returncode)
    if not RESULT.exists():
        raise RuntimeError(f"测试已运行但未生成结果文件: {RESULT}")


def write_report(result: dict) -> None:
    clean = result["clean"]
    noisy = result["perturbed"]
    lines = [
        "# 睡眠质量评估算法验证报告",
        "",
        "> 本报告由 `scripts/sleep/validate_sleep_edf.py` 自动生成，数字来自 Kotlin 单元测试的实际运行结果。",
        "> 小米健康官方评分公式未公开，本项目不宣称与官方逐分一致；评估基准采用 AASM 四阶段分段口径、NSF 成人睡眠时长建议与临床常用睡眠效率/潜伏期/WASO 指标。",
        "",
        "## 1. 数据集与验证口径",
        "",
        f"- 数据集：{result['dataset']}",
        f"- 来源：{result['sourceUrl']}",
        f"- 样本记录数：{result['recordCount']} 条夜间标注，共 {clean['epochs']} 个 30 秒 epoch",
        "- 标签映射：R&K 的 W→WAKE、1/2→LIGHT、3/4→DEEP、R→REM、M→WAKE，`?` 忽略",
        "- 裁剪：以首次入睡前 20 分钟至末次睡眠后 20 分钟为评估窗口，保留入睡潜伏期所需的前置清醒",
        "- 干净场景：直接把标注转换为阶段转移样本（每条样本带持续时间）",
        "- 加噪场景：3% 随机阶段翻转 + 5 段连续缺失（每段约 10 个 epoch）+ 1% 重复样本 + 随机乱序",
        "",
        "## 2. 分段准确率（30 秒 epoch 对齐评分）",
        "",
        "| 场景 | 准确率 | Cohen's Kappa | WAKE 召回 | LIGHT 召回 | DEEP 召回 | REM 召回 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for name, s in (("干净标注", clean), ("缺失/噪声/乱序", noisy)):
        r = s["recall"]
        lines.append(
            f"| {name} | {s['accuracy']*100:.2f}% | {s['kappa']:.3f} | "
            f"{r['WAKE']*100:.1f}% | {r['LIGHT']*100:.1f}% | {r['DEEP']*100:.1f}% | {r['REM']*100:.1f}% |"
        )

    def mae_row(label: str, key: str, unit: str) -> str:
        a = clean["metricsMae"].get(key, 0.0)
        b = noisy["metricsMae"].get(key, 0.0)
        return f"| {label} | {a:.2f} {unit} | {b:.2f} {unit} |"

    lines += [
        "",
        "## 3. 与标注推导指标的偏差（MAE，越小越好）",
        "",
        "| 指标 | 干净标注场景 | 缺失/噪声/乱序场景 |",
        "| --- | ---: | ---: |",
        mae_row("总睡眠时长 TST", "totalSleepMinutes", "分钟"),
        mae_row("睡眠效率 SE", "sleepEfficiencyPercent", "百分点"),
        mae_row("深睡占比", "deepPercent", "百分点"),
        mae_row("浅睡占比", "lightPercent", "百分点"),
        mae_row("REM 占比", "remPercent", "百分点"),
        "",
        "## 4. 评分稳定性与置信度",
        "",
        f"- 干净标注场景：平均分 {clean['meanScore']:.1f}，范围 {clean['minScore']:.1f}–{clean['maxScore']:.1f}，平均置信度 {clean['meanConfidence']:.1f}%",
        f"- 加噪场景：与干净场景评分 MAE {result['scoreMaePerturbedVsClean']:.2f} 分，平均置信度 {noisy['meanConfidence']:.1f}%",
        "- 阶段合并/短片段平滑/缺失补全会主动修正少量孤立或过短的 DEEP/REM 片段，因此即使是标注输入，准确率也不会机械地等于 100%。",
        "",
        "## 5. 逐条记录结果",
        "",
        "| 记录 | epoch 数 | 干净准确率 | 加噪准确率 | 干净 TST 误差 | 加噪 TST 误差 | 干净评分 | 干净置信度 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    clean_by_id = {r["id"]: r for r in clean["perRecord"]}
    noisy_by_id = {r["id"]: r for r in noisy["perRecord"]}
    for rec in result.get("records", []):
        c = clean_by_id[rec]
        nz = noisy_by_id[rec]
        lines.append(
            f"| {rec} | {c['epochs']} | {c['accuracy']*100:.2f}% | {nz['accuracy']*100:.2f}% | "
            f"{c['tstErrorMinutes']:.1f} 分 | {nz['tstErrorMinutes']:.1f} 分 | {c['score']:.1f} | {c['confidence']:.1f}% |"
        )
    lines += [
        "",
        "## 6. 结论与限制",
        "",
        "- 算法在 Sleep-EDF 标注子集上可以稳定完成 WAKE/LIGHT/DEEP/REM 四阶段分段并输出 0–100 评分与完整指标。",
        "- 该验证衡量的是阶段分段与指标推导误差；由于公开数据与手环光学/体动信号存在域差异，真实手环数据仍可能受佩戴松紧、翻身噪声影响，置信度与数据质量告警会提示异常。",
        "- 睡眠评分不是医疗诊断结论；小米健康官方评分公式未公开，因此不能声称与小米运动健康 App 分数逐分一致。",
        "",
        "## 7. 复现方式",
        "",
        "```powershell",
        "python scripts/sleep/validate_sleep_edf.py",
        "```",
        "",
        "脚本会下载并缓存 Sleep-EDF Hypnogram 到 `.tmp-sleep-edf/`，生成 fixture 后运行 `SleepDatasetValidationTest` 并重新生成本报告与 `docs/sleep/validation-results.json`。",
        "",
    ]
    REPORT_MD.parent.mkdir(parents=True, exist_ok=True)
    REPORT_MD.write_text("\n".join(lines), encoding="utf-8")
    REPORT_JSON.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"report: {REPORT_MD}")
    print(f"result: {REPORT_JSON}")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--prepare-only", action="store_true")
    ap.add_argument("--report-only", action="store_true")
    args = ap.parse_args()
    if not args.report_only:
        build_fixture()
    if args.prepare_only:
        return
    if not args.report_only:
        run_kotlin_validation()
    if not RESULT.exists():
        raise SystemExit(f"缺少结果文件: {RESULT}")
    write_report(json.loads(RESULT.read_text(encoding="utf-8")))


if __name__ == "__main__":
    sys.exit(main())