<template>
  <div class="space-y-3">
    <!-- 工具条：类型筛选 + 导入 + 刷新 -->
    <div class="flex flex-wrap items-center gap-2">
      <div class="flex items-center gap-0.5 p-0.5 rounded-full bg-surface border border-border">
        <button v-for="t in TYPE_FILTERS" :key="t.key" @click="type = t.key"
          class="px-3 py-1.5 rounded-full text-xs transition-colors"
          :class="type === t.key ? 'bg-surface-alt text-on-surface font-semibold' : 'text-muted hover:text-on-surface'">
          {{ t.label }}
        </button>
      </div>
      <div class="flex items-center gap-2 ml-auto">
        <button @click="openImport"
          class="px-3 py-1.5 rounded-lg bg-primary text-on-primary text-xs font-semibold hover:bg-primary-hover transition-colors flex items-center gap-1.5">
          <span class="material-symbols-outlined text-base">upload</span>导入插件包
        </button>
        <button @click="loadPlugins" :disabled="loading"
          class="w-8 h-8 rounded-lg bg-surface border border-border text-muted hover:text-on-surface flex items-center justify-center transition-colors disabled:opacity-50"
          title="刷新插件列表">
          <span class="material-symbols-outlined text-base" :class="{ 'animate-spin': loading }">refresh</span>
        </button>
      </div>
    </div>

    <p v-if="error" class="text-xs text-error bg-error/10 border border-error/30 rounded-lg px-3 py-2 break-words">{{ error }}</p>
    <p v-if="!isAdmin" class="text-[11px] text-muted leading-relaxed">
      安装、启停、卸载与保存配置仅管理员可操作；当前账号可查看插件与执行已声明页面的动作。
    </p>

    <!-- ===== 导入插件包：选择文件 → 清单与权限 → 安装 ===== -->
    <div v-if="importing" class="rounded-xl border border-border bg-surface p-3 sm:p-4">
      <div class="flex items-center gap-2 mb-3">
        <span class="material-symbols-outlined text-primary text-lg">inventory_2</span>
        <p class="text-on-surface text-sm font-semibold flex-1">导入插件包</p>
        <button @click="closeImport" class="w-7 h-7 rounded-full text-muted hover:text-on-surface hover:bg-surface-hover flex items-center justify-center" title="关闭">
          <span class="material-symbols-outlined text-base">close</span>
        </button>
      </div>

      <input ref="fileInput" type="file" accept=".zip,.json" class="hidden" @change="onPickFile">
      <div class="flex flex-wrap items-center gap-2">
        <button @click="fileInput && fileInput.click()" :disabled="busy"
          class="px-3 py-1.5 rounded-lg bg-surface-alt border border-border text-on-surface text-xs hover:bg-surface-hover transition-colors flex items-center gap-1.5 disabled:opacity-50">
          <span class="material-symbols-outlined text-base">folder_open</span>选择 zip 包
        </button>
        <span class="text-muted text-[11px] min-w-0 truncate">
          <template v-if="pickedFile">{{ pickedFile.name }} · {{ fmtSize(pickedFile.size) }}</template>
          <template v-else>支持统一 zip（plugin.json）与旧格式 .theme.json / .card.json</template>
        </span>
      </div>

      <p v-if="importError" class="mt-2 text-xs text-error break-words">{{ importError }}</p>
      <p v-if="busy" class="mt-2 text-xs text-muted flex items-center gap-1.5">
        <span class="material-symbols-outlined text-sm animate-spin">progress_activity</span>
        {{ validating ? '服务端解析中…' : '安装中…' }}
      </p>

      <template v-if="validation">
        <div class="mt-3 flex items-center gap-3">
          <div class="w-10 h-10 rounded-xl flex items-center justify-center flex-shrink-0 text-base font-semibold"
            :class="typeMeta(validation.manifest?.type).iconCls">
            {{ (validation.manifest?.name || 'P').slice(0, 1) }}
          </div>
          <div class="min-w-0">
            <p class="text-on-surface text-sm font-semibold flex items-center gap-1.5 flex-wrap">
              {{ validation.manifest?.name || '未命名插件' }}
              <span class="text-[10px] px-1.5 py-0.5 rounded border" :class="typeMeta(validation.manifest?.type).cls">
                {{ typeMeta(validation.manifest?.type).label }}
              </span>
            </p>
            <p class="text-muted text-[11px] truncate">{{ validation.manifest?.id }} · v{{ validation.manifest?.version }}</p>
          </div>
        </div>

        <dl class="grid grid-cols-[80px_1fr] gap-y-1 gap-x-2 text-[11px] mt-3">
          <dt class="text-muted">作者</dt><dd class="text-on-surface break-all">{{ validation.manifest?.author || '未署名' }}</dd>
          <dt class="text-muted">文件</dt><dd class="text-on-surface">{{ validation.fileCount }} 个 · {{ fmtSize(validation.sizeBytes) }}</dd>
          <dt class="text-muted">安装内容</dt>
          <dd class="text-on-surface">
            <span v-if="validation.hasTheme">含主题配色</span>
            <span v-if="validation.hasTheme && validation.cardCount"> · </span>
            <span v-if="validation.cardCount">{{ validation.cardCount }} 张卡片</span>
            <span v-if="validation.jobCount">{{ validation.jobCount }} 个定时任务</span>
            <span v-if="!validation.hasTheme && !validation.cardCount && !validation.jobCount">功能插件（无主题 / 卡片 / 任务）</span>
          </dd>
          <dt class="text-muted">外部域名</dt>
          <dd class="text-on-surface break-all">{{ (validation.manifest?.httpHosts || []).join('、') || '无' }}</dd>
        </dl>

        <!-- 服务端校验项 -->
        <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">服务端校验</p>
        <ul class="space-y-1">
          <li v-for="c in validation.checks || []" :key="c.key" class="flex items-center gap-1.5 text-[11px]">
            <span class="material-symbols-outlined text-sm" :class="c.ok ? 'text-success' : 'text-error'">{{ c.ok ? 'check_circle' : 'cancel' }}</span>
            <span :class="c.ok ? 'text-muted' : 'text-error'">{{ c.label }}</span>
          </li>
        </ul>

        <ul v-if="(validation.warnings || []).length" class="mt-2 space-y-1">
          <li v-for="(w, i) in validation.warnings" :key="i" class="flex items-start gap-1.5 text-[11px] text-warning">
            <span class="material-symbols-outlined text-sm flex-shrink-0">warning</span><span class="break-words">{{ w }}</span>
          </li>
        </ul>

        <!-- 危险权限：逐项勾选确认 -->
        <template v-if="(validation.risky || []).length">
          <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">申请权限（逐项确认）</p>
          <div class="space-y-1.5">
            <label v-for="k in validation.risky" :key="k"
              class="flex items-start gap-2.5 p-2 rounded-lg border border-border bg-surface-alt cursor-pointer">
              <input type="checkbox" v-model="granted[k]" class="mt-0.5 w-4 h-4 accent-primary flex-shrink-0">
              <span class="min-w-0">
                <span class="text-on-surface text-xs block">{{ permText(k) }}</span>
                <span class="text-muted text-[10px] block font-code">{{ k }}</span>
              </span>
            </label>
          </div>
          <p class="text-muted text-[10px] mt-1.5 leading-relaxed">
            未勾选的权限不会授予；服务端要求全量确认后方可安装。未声明的能力一律拒绝并记入运行日志。
          </p>
        </template>
        <p v-else class="text-muted text-[10px] mt-2">未申请额外能力（素材与自身配置自动授予）。</p>

        <div class="flex items-center justify-end gap-2 mt-3">
          <button @click="closeImport" class="px-3 py-1.5 rounded-lg bg-surface-alt border border-border text-muted hover:text-on-surface text-xs transition-colors">取消</button>
          <button @click="doInstall" :disabled="busy || !canInstall"
            class="px-3 py-1.5 rounded-lg bg-primary text-on-primary text-xs font-semibold hover:bg-primary-hover transition-colors disabled:opacity-50">
            确认安装
          </button>
        </div>
      </template>
    </div>

    <!-- ===== 列表 + 详情 ===== -->
    <div class="grid grid-cols-1 lg:grid-cols-5 gap-3 items-start">
      <!-- 列表 -->
      <div class="lg:col-span-3 space-y-2">
        <p v-if="!filtered.length && !loading" class="text-center text-muted text-xs py-8 rounded-xl border border-dashed border-border">
          {{ plugins.length ? '该分类下还没有插件' : '还没有安装插件，点「导入插件包」开始' }}
        </p>
        <button v-for="p in filtered" :key="p.id" @click="select(p)"
          class="w-full flex items-start gap-3 p-3 rounded-xl border text-left transition-colors"
          :class="selectedId === p.id ? 'border-primary/60 bg-primary/5' : 'border-border bg-surface hover:bg-surface-hover'">
          <div class="w-10 h-10 rounded-xl flex items-center justify-center flex-shrink-0 text-base font-semibold"
            :class="typeMeta(p.type).iconCls">
            {{ (p.name || 'P').slice(0, 1) }}
          </div>
          <div class="flex-1 min-w-0">
            <p class="flex items-center gap-1.5 flex-wrap text-on-surface text-sm font-semibold">
              {{ p.name }}
              <span class="text-[10px] px-1.5 py-0.5 rounded border font-normal" :class="typeMeta(p.type).cls">{{ typeMeta(p.type).label }}</span>
              <span class="text-[10px] px-1.5 py-0.5 rounded border font-normal"
                :class="p.enabled ? 'text-success border-success/30 bg-success/10' : 'text-muted border-border bg-surface-alt'">
                {{ p.enabled ? '已启用' : '已停用' }}
              </span>
            </p>
            <p class="text-muted text-[11px] mt-0.5 truncate">{{ p.description || '无描述' }}</p>
            <p class="text-muted text-[10px] mt-1 flex items-center gap-1.5 flex-wrap">
              <span>v{{ p.version }}</span><span>·</span>
              <span class="truncate">{{ entryHint(p) }}</span>
            </p>
          </div>
          <span class="material-symbols-outlined text-muted text-base self-center flex-shrink-0">chevron_right</span>
        </button>
      </div>

      <!-- 详情：页内区块（桌面端吸附） -->
      <div class="lg:col-span-2 rounded-xl border border-border bg-surface p-3 sm:p-4 lg:sticky lg:top-24">
        <p v-if="!selected" class="text-muted text-xs leading-relaxed py-6 text-center">
          点击左侧任意插件查看详情、启用状态与配置。
        </p>
        <template v-else>
          <div class="flex items-center gap-2.5">
            <div class="w-11 h-11 rounded-xl flex items-center justify-center flex-shrink-0 text-lg font-semibold"
              :class="typeMeta(selected.type).iconCls">{{ (selected.name || 'P').slice(0, 1) }}</div>
            <div class="min-w-0">
              <p class="text-on-surface text-sm font-semibold flex items-center gap-1.5 flex-wrap">
                {{ selected.name }}
                <span class="text-[10px] px-1.5 py-0.5 rounded border font-normal" :class="typeMeta(selected.type).cls">{{ typeMeta(selected.type).label }}</span>
              </p>
              <p class="text-muted text-[10px] truncate">{{ selected.id }} · v{{ selected.version }} · {{ selected.author || '未署名' }}</p>
            </div>
          </div>

          <!-- 启用开关 -->
          <div class="flex items-center justify-between gap-3 py-2.5 mt-2 border-y border-border">
            <div class="min-w-0">
              <p class="text-on-surface text-xs flex items-center gap-1.5">
                <span class="w-1.5 h-1.5 rounded-full" :class="selected.enabled ? 'bg-success' : 'bg-muted'"></span>
                {{ selected.enabled ? '已启用' : '已停用' }}
              </p>
              <p class="text-muted text-[10px] mt-0.5">停用后入口隐藏、定时任务暂停，配置与数据保留</p>
            </div>
            <button @click="toggleEnabled(selected)" :disabled="detailBusy"
              class="w-10 h-6 rounded-full border flex-shrink-0 transition-colors disabled:opacity-50"
              :class="selected.enabled ? 'bg-primary/25 border-primary/50' : 'bg-surface-alt border-border'"
              :title="selected.enabled ? '停用插件' : '启用插件'">
              <span class="block w-4 h-4 rounded-full transition-transform"
                :class="selected.enabled ? 'translate-x-[18px] bg-primary' : 'translate-x-0.5 bg-muted'"></span>
            </button>
          </div>

          <!-- 权限 -->
          <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">权限</p>
          <div class="flex flex-wrap gap-1.5">
            <span v-for="k in selected.permissions || []" :key="k"
              class="text-[10px] px-1.5 py-0.5 rounded border border-border bg-surface-alt text-muted" :title="k">{{ permText(k) }}</span>
            <span v-if="!(selected.permissions || []).length" class="text-muted text-[11px]">无额外能力</span>
          </div>

          <!-- 主题类：配色预览 + 应用 -->
          <template v-if="selected.theme">
            <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">配色预览</p>
            <div class="grid grid-cols-4 gap-1.5">
              <div v-for="s in themeSwatches(selected.theme)" :key="s.label + s.value" class="min-w-0">
                <div class="h-7 rounded-md border border-border" :style="{ background: s.value }"></div>
                <p class="text-muted text-[9px] mt-0.5 truncate">{{ s.label }}</p>
              </div>
            </div>
            <button @click="emit('apply-theme', selected.theme)"
              class="w-full mt-2.5 px-3 py-1.5 rounded-lg bg-primary text-on-primary text-xs font-semibold hover:bg-primary-hover transition-colors flex items-center justify-center gap-1.5">
              <span class="material-symbols-outlined text-base">palette</span>应用此主题
            </button>
          </template>

          <!-- 卡片类：卡片清单 -->
          <template v-if="(selected.cards || []).length">
            <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">包含 {{ selected.cards.length }} 张卡片</p>
            <ul class="space-y-1">
              <li v-for="(c, i) in selected.cards" :key="i" class="flex items-center gap-1.5 text-[11px] text-on-surface">
                <span class="material-symbols-outlined text-sm text-primary">dashboard</span>
                <span class="truncate">{{ c.name || c.id || '未命名卡片' }}</span>
                <span class="text-muted text-[10px] truncate">{{ c.id }}</span>
              </li>
            </ul>
            <p class="text-muted text-[10px] mt-1.5">桌面卡片在 APK 端「添加卡片 → 集成卡片」添加到桌面。</p>
          </template>

          <!-- 功能类：配置表单 -->
          <template v-if="(selected.config || []).length">
            <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">配置</p>
            <div class="space-y-2">
              <div v-for="f in selected.config" :key="f.key">
                <div class="flex items-center gap-1.5 mb-1">
                  <label class="text-on-surface text-[11px]">{{ f.label || f.key }}</label>
                  <span v-if="f.required" class="text-error text-[10px]">*</span>
                  <span v-if="f.secret && secretSet[f.key]" class="text-[9px] px-1 rounded bg-success/15 text-success">已配置</span>
                </div>
                <select v-if="f.type === 'select'" v-model="configValues[f.key]"
                  class="w-full bg-background border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none">
                  <option value="">未设置</option>
                  <option v-for="o in f.options || []" :key="o" :value="o">{{ o }}</option>
                </select>
                <textarea v-else-if="f.type === 'textarea'" v-model="configValues[f.key]" rows="3"
                  class="w-full bg-background border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none resize-y"
                  :placeholder="f.placeholder || ''"></textarea>
                <button v-else-if="f.type === 'switch'" type="button" @click="toggleConfigSwitch(f.key)"
                  class="w-10 h-6 rounded-full border transition-colors"
                  :class="configValues[f.key] === 'true' ? 'bg-primary/25 border-primary/50' : 'bg-surface-alt border-border'">
                  <span class="block w-4 h-4 rounded-full transition-transform"
                    :class="configValues[f.key] === 'true' ? 'translate-x-[18px] bg-primary' : 'translate-x-0.5 bg-muted'"></span>
                </button>
                <input v-else v-model="configValues[f.key]"
                  :type="f.type === 'password' ? 'password' : f.type === 'number' ? 'number' : 'text'"
                  class="w-full bg-background border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none"
                  :placeholder="f.secret ? '留空表示保持原值' : (f.placeholder || '')">
                <p v-if="f.help" class="text-muted text-[10px] mt-0.5 leading-tight">{{ f.help }}</p>
              </div>
            </div>
            <div class="flex items-center gap-2 mt-2">
              <button @click="saveConfig(selected)" :disabled="configBusy"
                class="px-3 py-1.5 rounded-lg bg-primary text-on-primary text-xs font-semibold hover:bg-primary-hover transition-colors disabled:opacity-50">保存配置</button>
              <span v-if="configMsg" class="text-[10px]" :class="configErr ? 'text-error' : 'text-success'">{{ configMsg }}</span>
            </div>
          </template>

          <!-- 功能类：声明式页面（按 screens 渲染：表单 / 列表 / 详情） -->
          <template v-if="(selected.screens || []).length">
            <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">功能页</p>
            <div class="space-y-2.5">
              <div v-for="s in selected.screens" :key="s.id" class="rounded-lg border border-border bg-background p-2.5">
                <p class="text-on-surface text-xs font-semibold flex items-center gap-1.5">
                  {{ s.title || s.id }}
                  <span class="text-[9px] px-1 py-0.5 rounded border border-border bg-surface-alt text-muted font-normal">{{ screenTypeText(s.type) }}</span>
                </p>
                <p v-if="s.description" class="text-muted text-[10px] mt-0.5 leading-relaxed">{{ s.description }}</p>

                <!-- 表单页：填写字段 → 提交动作 -->
                <template v-if="s.type !== 'list' && s.type !== 'detail'">
                  <div class="space-y-1.5 mt-2">
                    <div v-for="f in s.fields || []" :key="f.key">
                      <label class="text-muted text-[10px] block mb-0.5">{{ f.label || f.key }}<span v-if="f.required" class="text-error"> *</span></label>
                      <select v-if="f.type === 'select'" v-model="screenState(s.id)[f.key]"
                        class="w-full bg-surface border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none">
                        <option value="">未选择</option>
                        <option v-for="o in f.options || []" :key="o" :value="o">{{ o }}</option>
                      </select>
                      <textarea v-else-if="f.type === 'textarea'" v-model="screenState(s.id)[f.key]" :rows="f.maxLines || 3"
                        class="w-full bg-surface border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none resize-y"
                        :placeholder="f.placeholder || ''"></textarea>
                      <input v-else-if="f.type === 'switch'" type="checkbox" v-model="screenState(s.id)[f.key]"
                        class="w-4 h-4 accent-primary">
                      <input v-else v-model="screenState(s.id)[f.key]"
                        :type="f.type === 'number' ? 'number' : f.type === 'password' ? 'password' : 'text'"
                        class="w-full bg-surface border border-border rounded-lg px-2.5 py-1.5 text-on-surface text-xs focus:border-primary focus:outline-none"
                        :placeholder="f.placeholder || ''">
                    </div>
                  </div>
                </template>

                <!-- 列表页 / 详情页：动作返回数据 → 按路径渲染 -->
                <template v-else>
                  <template v-if="s.type !== 'list'">
                    <div v-if="screenResults[s.id] && (s.detailFields || []).length" class="mt-2 rounded-lg border border-border bg-surface-alt px-2.5 py-1.5">
                      <div v-for="d in s.detailFields" :key="d.label + d.path" class="flex items-start gap-2 py-0.5 text-[11px]">
                        <span class="text-muted flex-shrink-0">{{ d.label }}</span>
                        <span class="text-on-surface break-words min-w-0">{{ detailText(screenResults[s.id].json, d.path) }}</span>
                      </div>
                    </div>
                  </template>
                  <template v-else>
                    <ul v-if="screenItems(s).length" class="mt-2 rounded-lg border border-border bg-surface-alt divide-y divide-border overflow-hidden">
                      <li v-for="(item, i) in screenItems(s)" :key="i">
                        <button @click="toggleItem(s.id, i)"
                          class="w-full flex items-start gap-2 px-2.5 py-1.5 text-left hover:bg-surface-hover transition-colors">
                          <span class="min-w-0 flex-1">
                            <span class="text-on-surface text-[11px] block truncate">{{ detailText(item, s.item?.titlePath) || '未命名' }}</span>
                            <span v-if="s.item?.subtitlePath && detailText(item, s.item.subtitlePath)" class="text-muted text-[10px] block truncate">{{ detailText(item, s.item.subtitlePath) }}</span>
                          </span>
                          <span v-if="s.item?.badgePath && detailText(item, s.item.badgePath)"
                            class="text-[10px] px-1.5 py-0.5 rounded border border-border bg-surface text-muted flex-shrink-0">
                            {{ detailText(item, s.item.badgePath) }}
                          </span>
                          <span v-if="(s.detailFields || []).length" class="material-symbols-outlined text-muted text-sm flex-shrink-0">
                            {{ expandedItems[s.id] === i ? 'expand_less' : 'expand_more' }}
                          </span>
                        </button>
                        <div v-if="expandedItems[s.id] === i && (s.detailFields || []).length"
                          class="px-2.5 pb-1.5 bg-surface">
                          <div v-for="d in s.detailFields" :key="d.label + d.path" class="flex items-start gap-2 py-0.5 text-[11px]">
                            <span class="text-muted flex-shrink-0">{{ d.label }}</span>
                            <span class="text-on-surface break-words min-w-0">{{ detailText(item, d.path) }}</span>
                          </div>
                        </div>
                      </li>
                    </ul>
                    <p v-if="screenItemTotal(s) > LIST_RENDER_LIMIT" class="text-muted text-[10px] mt-1">
                      共 {{ screenItemTotal(s) }} 项，仅显示前 {{ LIST_RENDER_LIMIT }} 项
                    </p>
                  </template>
                </template>

                <button @click="runScreen(selected, s)" :disabled="!!screenBusy[s.id] || !selected.enabled"
                  class="mt-2 px-3 py-1.5 rounded-lg bg-surface-alt border border-border text-on-surface text-xs hover:bg-surface-hover transition-colors disabled:opacity-50 flex items-center gap-1.5">
                  <span class="material-symbols-outlined text-sm" :class="{ 'animate-spin': screenBusy[s.id] }">
                    {{ screenBusy[s.id] ? 'progress_activity' : 'play_arrow' }}
                  </span>
                  {{ screenActionLabel(s) }}
                </button>
                <p v-if="!selected.enabled" class="text-muted text-[10px] mt-1">插件已停用，需启用后才能执行。</p>
                <p v-if="screenErr[s.id]" class="text-error text-[10px] mt-1 break-words">{{ screenErr[s.id] }}</p>
                <div v-if="screenResults[s.id] && s.type !== 'list' && s.type !== 'detail'"
                  class="mt-2 rounded-lg border border-border bg-surface-alt px-2.5 py-2 text-[11px] whitespace-pre-wrap break-words max-h-56 overflow-y-auto"
                  :class="[screenResults[s.id].empty ? 'text-muted' : 'text-on-surface', screenResults[s.id].mono ? 'font-code' : '']">
                  {{ screenResults[s.id].text }}
                </div>
              </div>
            </div>
          </template>

          <!-- 定时任务：清单声明 + 运行状态（最近执行 / 下次执行 / 错误） -->
          <template v-if="(selected.jobs || []).length">
            <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">定时任务</p>
            <ul class="space-y-1.5">
              <li v-for="j in selected.jobs" :key="j.id" class="rounded-lg border border-border bg-background px-2.5 py-1.5">
                <p class="flex items-center gap-1.5 flex-wrap text-[11px] text-on-surface">
                  <span class="material-symbols-outlined text-sm text-info">schedule</span>
                  <span class="font-semibold">{{ j.name || j.id }}</span>
                  <span class="text-muted">每 {{ j.every }}</span>
                  <span v-if="!selected.enabled" class="text-[9px] px-1 rounded border border-border text-muted">已暂停</span>
                </p>
                <p v-if="j.entity?.id" class="text-muted text-[10px] mt-0.5 break-all">发布 → {{ j.entity.id }}</p>
                <template v-if="jobState(selected.id, j.id)">
                  <p class="text-muted text-[10px] mt-0.5">
                    最近 {{ fmtTime(jobState(selected.id, j.id).lastRun) }}
                    <template v-if="jobState(selected.id, j.id).nextRun"> · 下次 {{ fmtTime(jobState(selected.id, j.id).nextRun) }}</template>
                    <template v-if="jobState(selected.id, j.id).lastState"> · 值 {{ jobState(selected.id, j.id).lastState }}</template>
                  </p>
                  <p v-if="jobState(selected.id, j.id).lastError" class="text-error text-[10px] mt-0.5 break-words">
                    {{ jobState(selected.id, j.id).lastError }}
                  </p>
                </template>
                <p v-else class="text-muted text-[10px] mt-0.5">尚未执行（启用后按周期运行）</p>
              </li>
            </ul>
          </template>

          <!-- 安装信息 + 卸载 -->
          <p class="text-muted text-[10px] tracking-wider mt-3 mb-1.5">安装信息</p>
          <dl class="grid grid-cols-[64px_1fr] gap-y-1 text-[11px]">
            <dt class="text-muted">入口</dt><dd class="text-on-surface break-words">{{ entryHint(selected) }}</dd>
            <dt class="text-muted">定时任务</dt><dd class="text-on-surface">{{ (selected.jobs || []).length ? selected.jobs.length + ' 个' : '无' }}</dd>
            <dt class="text-muted">体积</dt><dd class="text-on-surface">{{ fmtSize(selected.sizeBytes) }}</dd>
            <dt class="text-muted">安装于</dt><dd class="text-on-surface">{{ (selected.installedAt || '').slice(0, 10) || '—' }}</dd>
          </dl>
          <button @click="uninstall(selected)" :disabled="detailBusy"
            class="w-full mt-2.5 px-3 py-1.5 rounded-lg border border-error/35 bg-error/10 text-error text-xs hover:bg-error/20 transition-colors disabled:opacity-50 flex items-center justify-center gap-1.5">
            <span class="material-symbols-outlined text-base">delete</span>卸载插件
          </button>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
// 插件中心：主题 / 卡片 / 功能 三类插件统一以 zip 安装。
// 插件不执行任意代码——本组件只读取清单渲染声明式界面，动作一律交给服务端代发请求。
import { ref, reactive, computed, watch, onMounted } from 'vue'
import api from '@/api'
import { auth } from '@/store'

const emit = defineEmits(['apply-theme'])

const isAdmin = computed(() => !!auth.isAdmin)

const TYPE_FILTERS = [
  { key: 'all', label: '全部' },
  { key: 'theme', label: '主题' },
  { key: 'card', label: '卡片' },
  { key: 'feature', label: '功能' },
]
const TYPE_META = {
  theme: { label: '主题', cls: 'text-accent border-accent/30 bg-accent/10', iconCls: 'bg-accent/15 text-accent' },
  card: { label: '卡片', cls: 'text-primary border-primary/30 bg-primary/10', iconCls: 'bg-primary/15 text-primary' },
  feature: { label: '功能', cls: 'text-info border-info/30 bg-info/10', iconCls: 'bg-info/15 text-info' },
  bundle: { label: '合集', cls: 'text-success border-success/30 bg-success/10', iconCls: 'bg-success/15 text-success' },
}
function typeMeta(t) {
  return TYPE_META[t] || { label: t || '插件', cls: 'text-muted border-border bg-surface-alt', iconCls: 'bg-surface-alt text-muted' }
}

// 权限中文说明（assets / prefs 属于插件自身范围，服务端自动授予，不参与勾选）
const PERM_TEXT = {
  http: '访问外部 HTTPS 接口',
  notify: '发送通知',
  ai: '调用已配置的 AI 接口',
  'ha.service': '调用 Home Assistant 服务',
  'entities.publish': '发布 HA 传感器',
  'data.read': '读取服务器实体数据（只读）',
  assets: '读写自身素材',
  prefs: '读写自身配置',
}
function permText(k) {
  return PERM_TEXT[k] || k
}

const plugins = ref([])
// 定时任务运行状态（GET /plugins 随列表一起返回，避免额外请求）
const jobStatuses = ref([])
const loading = ref(false)
const error = ref('')
const type = ref('all')
const selectedId = ref('')
const detailBusy = ref(false)

const filtered = computed(() =>
  plugins.value.filter((p) => type.value === 'all' || p.type === type.value)
)
const selected = computed(() => plugins.value.find((p) => p.id === selectedId.value) || null)

async function loadPlugins() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const { data } = await api.plugins()
    plugins.value = data?.plugins || []
    jobStatuses.value = data?.jobs || []
    if (selectedId.value && !plugins.value.some((p) => p.id === selectedId.value)) selectedId.value = ''
  } catch (e) {
    error.value = e.message || '插件列表加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(loadPlugins)

function select(p) {
  selectedId.value = selectedId.value === p.id ? '' : p.id
}

function fmtSize(n) {
  const b = Number(n) || 0
  if (b < 1024) return b + ' B'
  if (b < 1024 * 1024) return (b / 1024).toFixed(1) + ' KB'
  return (b / 1024 / 1024).toFixed(1) + ' MB'
}

// 入口说明：主题进「我的主题」，卡片在 APK 端加到桌面，功能由清单 entries 声明
function entryHint(p) {
  if (p.type === 'theme') return '主题风格 → 我的主题'
  if (p.type === 'card') return '桌面 → 添加卡片 → 集成卡片'
  const labels = (p.entries || []).map((e) => e.label).filter(Boolean)
  return labels.length ? '设置 → ' + labels.join(' / ') : '设置 → 插件中心 → 功能页'
}

// ---- 权限 / 启停 / 卸载 ----
async function toggleEnabled(p) {
  if (detailBusy.value) return
  detailBusy.value = true
  error.value = ''
  try {
    const { data } = p.enabled ? await api.pluginDisable(p.id) : await api.pluginEnable(p.id)
    if (data?.plugin) replacePlugin(data.plugin)
    // 定时任务随启停立即开始 / 暂停，同步刷新运行状态
    try {
      const jobs = await api.pluginJobs()
      jobStatuses.value = jobs.data?.jobs || []
    } catch {
      /* 状态刷新失败不影响启停结果 */
    }
  } catch (e) {
    error.value = e.message || '操作失败'
  } finally {
    detailBusy.value = false
  }
}

async function uninstall(p) {
  if (detailBusy.value) return
  if (!confirm(`卸载插件「${p.name}」？插件的配置与数据将一并删除。`)) return
  detailBusy.value = true
  error.value = ''
  try {
    await api.pluginDelete(p.id)
    if (selectedId.value === p.id) selectedId.value = ''
    await loadPlugins()
  } catch (e) {
    error.value = e.message || '卸载失败'
  } finally {
    detailBusy.value = false
  }
}

function replacePlugin(rec) {
  const i = plugins.value.findIndex((x) => x.id === rec.id)
  if (i >= 0) plugins.value.splice(i, 1, rec)
  else plugins.value.push(rec)
}

// ---- 导入流程 ----
const fileInput = ref(null)
const importing = ref(false)
const pickedFile = ref(null)
const validation = ref(null)
const granted = reactive({})
const busy = ref(false)
const validating = ref(false)
const importError = ref('')

const canInstall = computed(() => {
  const risky = validation.value?.risky || []
  return risky.every((k) => granted[k])
})

function openImport() {
  importing.value = true
  importError.value = ''
}

function closeImport() {
  importing.value = false
  pickedFile.value = null
  validation.value = null
  importError.value = ''
  for (const k of Object.keys(granted)) delete granted[k]
  if (fileInput.value) fileInput.value.value = ''
}

async function onPickFile(e) {
  const f = e.target.files && e.target.files[0]
  e.target.value = ''
  if (!f) return
  pickedFile.value = f
  validation.value = null
  importError.value = ''
  for (const k of Object.keys(granted)) delete granted[k]
  busy.value = true
  validating.value = true
  try {
    const { data } = await api.pluginValidate(f)
    validation.value = data || null
    // 默认全部勾选，用户可逐项取消
    for (const k of data?.risky || []) granted[k] = true
  } catch (err) {
    importError.value = err.message || '解析插件包失败'
  } finally {
    busy.value = false
    validating.value = false
  }
}

async function doInstall() {
  if (!pickedFile.value || !canInstall.value || busy.value) return
  busy.value = true
  validating.value = false
  importError.value = ''
  try {
    const perms = Object.keys(granted).filter((k) => granted[k])
    const { data } = await api.pluginInstall(pickedFile.value, perms)
    const rec = data?.plugin
    closeImport()
    await loadPlugins()
    if (rec?.id) selectedId.value = rec.id
  } catch (e) {
    importError.value = e.message || '安装失败'
  } finally {
    busy.value = false
  }
}

// ---- 配置表单 ----
const configValues = reactive({})
const secretSet = reactive({})
const configBusy = ref(false)
const configMsg = ref('')
const configErr = ref(false)

watch(selectedId, (id) => {
  for (const k of Object.keys(configValues)) delete configValues[k]
  for (const k of Object.keys(secretSet)) delete secretSet[k]
  configMsg.value = ''
  configErr.value = false
  const p = plugins.value.find((x) => x.id === id)
  ensureScreens(p)
  if (!p) return
  // 列表 / 详情页不需要输入项：选中插件时自动加载一次（表单页仍由用户点运行）。
  for (const s of p.screens || []) {
    if ((s.type === 'list' || s.type === 'detail') && p.enabled) runScreen(p, s)
  }
  if ((p.config || []).length) loadConfig(p)
})

async function loadConfig(p) {
  try {
    const { data } = await api.pluginConfig(p.id)
    const values = data?.values || {}
    const set = data?.secretSet || {}
    for (const f of p.config || []) {
      configValues[f.key] = values[f.key] ?? (f.default || '')
      if (f.secret) secretSet[f.key] = !!set[f.key]
    }
  } catch (e) {
    configMsg.value = e.message || '读取配置失败'
    configErr.value = true
  }
}

function toggleConfigSwitch(key) {
  configValues[key] = configValues[key] === 'true' ? 'false' : 'true'
}

async function saveConfig(p) {
  if (configBusy.value) return
  configBusy.value = true
  configMsg.value = ''
  configErr.value = false
  try {
    const values = {}
    for (const f of p.config || []) values[f.key] = configValues[f.key] ?? ''
    await api.pluginSaveConfig(p.id, values)
    configMsg.value = '配置已保存'
    // 密文字段：填了才算「已配置」，随后清空输入框，避免明文留在页面上
    for (const f of p.config || []) {
      if (!f.secret) continue
      if (String(configValues[f.key] || '').trim()) secretSet[f.key] = true
      configValues[f.key] = ''
    }
  } catch (e) {
    configMsg.value = e.message || '保存失败'
    configErr.value = true
  } finally {
    configBusy.value = false
  }
}

// ---- 功能页（screens：form 表单 / list 列表 / detail 详情）----
const screenInputs = reactive({})
const screenBusy = reactive({})
const screenErr = reactive({})
const screenResults = reactive({})
// 列表页展开项（按页面 id 记录当前展开下标）
const expandedItems = reactive({})
// 页面请求令牌（非响应式即可）：用于丢弃切换插件后返回的过期结果
const screenTokens = {}

const SCREEN_TYPE_TEXT = { form: '表单', list: '列表', detail: '详情' }
function screenTypeText(t) {
  return SCREEN_TYPE_TEXT[t] || '表单'
}

function screenActionLabel(s) {
  if (s.submitLabel) return s.submitLabel
  return s.type === 'list' || s.type === 'detail' ? '刷新' : '运行'
}

// 按当前插件初始化各页面输入（默认值取自字段声明）
function ensureScreens(p) {
  for (const o of [screenInputs, screenBusy, screenErr, screenResults, expandedItems]) {
    for (const k of Object.keys(o)) delete o[k]
  }
  for (const s of p?.screens || []) {
    const init = {}
    for (const f of s.fields || []) {
      init[f.key] = f.type === 'switch' ? /^(true|1|on)$/i.test(String(f.default || '')) : (f.default ?? '')
    }
    screenInputs[s.id] = init
  }
}
const NO_STATE = {}
function screenState(sid) {
  return screenInputs[sid] || NO_STATE
}

function buildInput(s) {
  const src = screenState(s.id)
  const out = {}
  for (const f of s.fields || []) {
    const v = src[f.key]
    if (f.type === 'switch') out[f.key] = !!v
    else if (f.type === 'number') out[f.key] = v === '' || v == null ? 0 : Number(v)
    else out[f.key] = v ?? ''
  }
  return out
}

// 点路径取值：支持 choices.0.message.content 这类数组下标路径
function getPath(obj, path) {
  if (!path) return obj
  let cur = obj
  for (const seg of String(path).split('.')) {
    if (cur === null || cur === undefined) return undefined
    if (seg === '') continue
    if (Array.isArray(cur)) {
      if (!/^\d+$/.test(seg)) return undefined
      cur = cur[Number(seg)]
    } else if (typeof cur === 'object') {
      cur = cur[seg]
    } else {
      return undefined
    }
  }
  return cur
}

function formatResult(result, spec = {}) {
  const raw = spec.path ? getPath(result?.json, spec.path) : (result?.text || result?.json)
  const base = { json: result?.json ?? null }
  if (raw === undefined || raw === null || raw === '' || (typeof raw === 'object' && !Object.keys(raw).length)) {
    return { ...base, text: spec.empty || '动作已完成，但没有返回内容', empty: true, mono: false }
  }
  if (typeof raw === 'object') return { ...base, text: JSON.stringify(raw, null, 2), empty: false, mono: true }
  return { ...base, text: String(raw), empty: false, mono: false }
}

// 列表页：按 itemsPath 取数组（限制渲染条数，避免超大列表卡死页面）
const LIST_RENDER_LIMIT = 300
function screenItems(s) {
  return screenItemTotal(s) ? screenRawItems(s).slice(0, LIST_RENDER_LIMIT) : []
}

function screenRawItems(s) {
  const raw = getPath(screenResults[s.id]?.json, s.itemsPath)
  return Array.isArray(raw) ? raw : []
}

function screenItemTotal(s) {
  return screenRawItems(s).length
}

// 详情页 / 列表项：按路径取展示文本
function detailText(obj, path) {
  const v = getPath(obj, path)
  if (v === undefined || v === null) return ''
  if (typeof v === 'object') return JSON.stringify(v)
  return String(v)
}

function toggleItem(sid, i) {
  expandedItems[sid] = expandedItems[sid] === i ? -1 : i
}

// ---- 定时任务状态 ----
function jobState(pluginId, jobId) {
  return jobStatuses.value.find((j) => j.pluginId === pluginId && j.jobId === jobId) || null
}

function fmtTime(iso) {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

async function runScreen(p, s) {
  if (screenBusy[s.id]) return
  // 请求令牌：切换插件后旧请求返回时不能覆盖当前插件的页面状态
  const token = (screenTokens[s.id] || 0) + 1
  screenTokens[s.id] = token
  screenBusy[s.id] = true
  screenErr[s.id] = ''
  delete screenResults[s.id]
  try {
    const { data } = await api.pluginAction(p.id, s.action, buildInput(s))
    if (screenTokens[s.id] !== token) return
    const result = data?.result || {}
    screenResults[s.id] = formatResult(result, s.result || {})
    if (result.status && result.status >= 400) {
      screenErr[s.id] = `服务端返回 HTTP ${result.status}`
    }
  } catch (e) {
    if (screenTokens[s.id] === token) screenErr[s.id] = e.message || '执行失败'
  } finally {
    if (screenTokens[s.id] === token) screenBusy[s.id] = false
  }
}

// ---- 主题预览色块（web 优先，否则映射 ThemeSpec 兼容字段）----
function themeSwatches(t) {
  if (!t) return []
  const w = t.web || null
  const c = t.colors || {}
  const list = w
    ? [
        ['主色', w.primary], ['背景', w.background], ['表面', w.surface], ['正文', w.onSurface],
        ['次要文字', w.muted], ['分隔线', w.border], ['强调色', w.accent],
        ['成功', w.success], ['警告', w.warning], ['错误', w.error], ['信息', w.info],
      ]
    : [
        ['主色', c.accent], ['背景', c.bgBase], ['表面', c.cardBg], ['正文', c.textHi],
        ['次要文字', c.textMid], ['分隔线', c.divider], ['强调色', c.accent],
      ]
  return list
    .filter(([, v]) => typeof v === 'string' && v.trim())
    .map(([label, value]) => ({ label, value: value.trim() }))
}
</script>
