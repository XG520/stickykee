package handler

import (
	"context"
	"encoding/json"
	"strings"

	"stickykee/server/internal/ha/client"
	"stickykee/server/internal/store"
)

// BandEntityDefinition 表示按 HA mobile_app 官方 register_sensor 协议生成的实体定义。
// 手环实体统一来自 SENSOR_DEFS 中 band_* 项，保证后端登记、HA 注册与查询接口使用同一份定义。
type BandEntityDefinition struct {
	Type              string `json:"type"`
	UniqueID          string `json:"unique_id"`
	Name              string `json:"name"`
	Icon              string `json:"icon"`
	UnitOfMeasurement any    `json:"unit_of_measurement"`
	DeviceClass       any    `json:"device_class"`
	StateClass        any    `json:"state_class"`
	EntityCategory    any    `json:"entity_category"`
}

// bandEntityDefinitions 返回全部手环实体的 HA 官方定义（未设置字段显式 null，
// 与 register_sensor 更新语义一致：显式 null 才能清掉 HA 侧历史误标字段）。
func bandEntityDefinitions() []BandEntityDefinition {
	nullIfEmpty := func(s string) any {
		if s == "" {
			return nil
		}
		return s
	}
	defs := sensorDefsByPrefix("band_")
	out := make([]BandEntityDefinition, 0, len(defs))
	for _, d := range defs {
		out = append(out, BandEntityDefinition{
			Type:              "sensor",
			UniqueID:          d.Key,
			Name:              d.Name,
			Icon:              d.Icon,
			UnitOfMeasurement: nullIfEmpty(d.Unit),
			DeviceClass:       nullIfEmpty(d.DeviceClass),
			StateClass:        nullIfEmpty(d.StateClass),
			EntityCategory:    nullIfEmpty(d.Category),
		})
	}
	return out
}

func sensorDefsByPrefix(prefix string) []SensorDef {
	out := make([]SensorDef, 0)
	for _, d := range SENSOR_DEFS {
		if strings.HasPrefix(d.Key, prefix) {
			out = append(out, d)
		}
	}
	return out
}

// mobileAppRegistrationPayload 生成符合 HA mobile_app 官方注册接口
// POST /api/mobile_app/registrations 的设备配置。
// 注意：os_version 必须始终非空，否则 HA 每次启动 async_setup_entry 会 KeyError('os_version')。
func mobileAppRegistrationPayload(deviceID, deviceName, manufacturer, model, osName, osVersion string) map[string]any {
	if manufacturer == "" {
		manufacturer = "web"
	}
	if model == "" {
		model = "browser"
	}
	if osName == "" {
		osName = "web"
	}
	if osVersion == "" {
		osVersion = Version
	}
	return map[string]any{
		"app_id":              "stickykee",
		"app_name":            "stickykee",
		"app_version":         Version,
		"device_id":           deviceID,
		"device_name":         deviceName,
		"manufacturer":        manufacturer,
		"model":               model,
		"os_name":             osName,
		"os_version":          osVersion,
		"supports_encryption": false,
	}
}

// bandRegistrationPayload 生成手环设备在 HA 中的 mobile_app 注册配置。
func bandRegistrationPayload(dev *Device, cfg store.BandDevice) map[string]any {
	name := cfg.Name
	if name == "" {
		name = cfg.BandDeviceID
	}
	devID := "stickykee_" + dev.DevID
	return mobileAppRegistrationPayload(devID, name, cfg.Manufacturer, cfg.Model, "band", cfg.OSVersion)
}

// bandRegistrationUpdatePayload 是 HA mobile_app webhook 官方 update_registration 命令负载，
// 支持设备重连/改名/换型号后同步设备注册表中的显示名与型号信息。
func bandRegistrationUpdatePayload(cfg store.BandDevice) map[string]any {
	return map[string]any{
		"type": "update_registration",
		"data": map[string]any{
			"device_name":  cfg.Name,
			"manufacturer": cfg.Manufacturer,
			"model":        cfg.Model,
			"os_name":      "band",
			"os_version":   cfg.OSVersion,
			"app_version":  Version,
		},
	}
}

// updateBandRegistration 调用 HA mobile_app update_registration 命令更新设备元数据。
func (h *Sensors) updateBandRegistration(ctx context.Context, rest *client.Rest, reg *mobileReg, cfg store.BandDevice) error {
	if reg == nil || reg.WebhookID == "" {
		return nil
	}
	return rest.PostJSON(ctx, "/api/webhook/"+reg.WebhookID, bandRegistrationUpdatePayload(cfg), nil)
}

// bandMetricValueToSensorValue 把持久化的指标转换为 HA 状态上报结构。
func bandMetricValueToSensorValue(v store.BandMetricValue) sensorValue {
	sv := sensorValue{State: v.State}
	if len(v.Attributes) > 0 && string(v.Attributes) != "{}" && string(v.Attributes) != "null" {
		var attrs map[string]any
		if json.Unmarshal(v.Attributes, &attrs) == nil && len(attrs) > 0 {
			sv.Attributes = attrs
		}
	}
	return sv
}
