<!-- 户型图页：可编辑平面图 + 2D/3D 切换 + 米家风格设备控制。
     文档存 user_prefs 的 floorplan_doc key（JSON），编辑后 800ms 防抖保存。
     查看态：点击设备图标弹控制窗（复用 EntityMoreInfo）、房间高亮浮层、移动端底部胶囊条。
     编辑态（仅桌面）：拖放设备、画墙/画房间、背景图上传、设备图标自定义。 -->
<template>
  <div :style="diveEntryStyle" style="will-change:opacity,transform">
    <!-- 页面标题只保留给屏读器 -->
    <h1 class="sr-only">户型图</h1>
  <!-- 高度必须是确定值：移动端也要给 h-*（仅 min-h 会让 h-full 百分比链失效，
       画布 holder 塌陷为 0 高 → 缩放控件锚到顶部压住工具条、画布不可见） -->
  <div class="flex flex-col border border-border rounded-2xl overflow-hidden h-[calc(100dvh-12rem)] min-h-[24rem] lg:h-[calc(100vh-13rem)] lg:min-h-[26rem] bg-background/30"
    :style="apkLandscape ? { height: 'calc(100dvh - 4.5rem)', minHeight: '14rem' } : null">
    <!-- 工具栏 -->
    <FloorplanToolbar
      :edit-mode="editMode" :can-edit="canEdit" @toggle-edit="toggleEdit"
      :tool="tool" @update:tool="setTool"
      :save-state="saveState" :floor-count="doc.floors.length"
      :can-undo="canUndo" :can-redo="canRedo"
      @add-floor="addFloor" @del-floor="delFloor" @bg-upload="onBgUpload" @save="saveNow"
      @undo="undo" @redo="redo"
    />

    <!-- 楼层切换 -->
    <div class="flex items-center gap-2 px-4 pt-3 pb-1 flex-wrap" @focusin.capture="pushHistory">
      <span class="text-muted text-xs font-body mr-1">楼层：</span>
      <button
        v-for="(f, i) in doc.floors" :key="f.id"
        class="px-3.5 py-1 rounded-full border text-xs font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
        :class="floorIdx === i ? 'border-primary/60 text-primary bg-primary/10' : 'border-border text-muted hover:text-on-surface'"
        :aria-pressed="floorIdx === i" @click="floorIdx = i"
      >{{ f.name }}</button>

      <!-- 画墙参数：墙高 / 墙厚 -->
      <div v-if="editMode && tool === 'wall'" class="flex items-center gap-3 ml-1">
        <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">height</span>
          <span>墙高</span>
          <input v-model.number="wallH" type="range" min="1.5" max="5" step="0.05" class="w-20 accent-primary cursor-pointer" :aria-label="'墙高 ' + wallH.toFixed(2) + ' 米'" />
          <span class="w-11 tabular-nums">{{ wallH.toFixed(2) }}m</span>
        </label>
        <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">width_normal</span>
          <span>墙厚</span>
          <input v-model.number="wallT" type="range" min="0.04" max="0.4" step="0.01" class="w-20 accent-primary cursor-pointer" :aria-label="'墙厚 ' + (wallT * 100).toFixed(0) + ' 厘米'" />
          <span class="w-11 tabular-nums">{{ (wallT * 100).toFixed(0) }}cm</span>
        </label>
      </div>

      <!-- 家具编辑工具（选中家具时）：旋转 / 宽深 / 删除 -->
      <div v-if="editMode && !tool && selectedLight" class="flex items-center gap-2 ml-1 flex-wrap">
        <span class="text-[11px] font-body text-amber-600 font-medium">灯光</span>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>类型</span>
          <UiSelect v-model="selectedLight.type" :options="lightTypeOptions" aria-label="灯光类型" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>颜色</span>
          <input v-model="selectedLight.color" type="color" class="w-6 h-6 rounded cursor-pointer" aria-label="灯光颜色" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>关联实体</span>
          <UiSelect v-model="selectedLight.entityId" :options="lightEntityOptions" class="w-48" aria-label="关联 Home Assistant 灯实体" />
        </label>
        <span v-if="selectedLight.entityId" class="text-[10px] font-body" :class="selectedLightEntity && isOn(selectedLightEntity) ? 'text-primary' : 'text-muted'">
          HA {{ selectedLightEntity ? (isOn(selectedLightEntity) ? '开启' : '关闭') : '等待状态' }}
        </span>
        <button v-if="selectedLight.entityId" type="button" class="flex items-center justify-center w-7 h-7 rounded-lg border border-border bg-surface-alt text-muted hover:text-primary transition-colors" title="切换关联的 HA 灯" aria-label="切换关联的 HA 灯" @click="toggleLightEntity(selectedLight)">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">power_settings_new</span>
        </button>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>亮度</span>
          <input v-model.number="selectedLight.intensity" type="range" min="0.2" max="2.5" step="0.05" class="w-16 accent-primary cursor-pointer" :aria-label="'灯光亮度 ' + selectedLight.intensity.toFixed(2)" />
          <span class="w-8 tabular-nums">{{ selectedLight.intensity.toFixed(1) }}</span>
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>范围</span>
          <input v-model.number="selectedLight.range" type="range" min="2" max="12" step="0.5" class="w-16 accent-primary cursor-pointer" :aria-label="'灯光范围 ' + selectedLight.range.toFixed(1) + ' 米'" />
          <span class="w-9 tabular-nums">{{ selectedLight.range.toFixed(1) }}m</span>
        </label>
        <template v-if="selectedLight.type === 'strip'">
          <label class="flex items-center gap-1 text-[11px] font-body text-muted">
            <span>长度</span>
            <input v-model.number="selectedLight.length" type="range" min="1" max="12" step="0.25" class="w-16 accent-primary cursor-pointer" :aria-label="'灯带长度 ' + selectedLight.length.toFixed(1) + ' 米'" />
            <span class="w-8 tabular-nums">{{ selectedLight.length.toFixed(1) }}m</span>
          </label>
          <label class="flex items-center gap-1 text-[11px] font-body text-muted">
            <span>方向</span>
            <input v-model.number="selectedLight.rotation" type="range" min="0" max="180" step="5" class="w-16 accent-primary cursor-pointer" :aria-label="'灯带方向 ' + selectedLight.rotation + ' 度'" />
            <span class="w-8 tabular-nums">{{ selectedLight.rotation }}°</span>
          </label>
        </template>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>高度</span>
          <input v-model.number="selectedLight.height" type="range" min="1.8" max="3.8" step="0.1" class="w-16 accent-primary cursor-pointer" :aria-label="'灯光高度 ' + selectedLight.height.toFixed(1) + ' 米'" />
          <span class="w-8 tabular-nums">{{ selectedLight.height.toFixed(1) }}m</span>
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <input v-model="selectedLight.enabled" type="checkbox" class="accent-primary" aria-label="启用灯光" />
          <span>参与渲染</span>
        </label>
        <button class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-error hover:border-error/50 transition-colors" title="删除灯光" @click="deleteSelectedLight">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
        </button>
      </div>

      <div v-if="editMode && !tool && selectedFurniture" class="flex items-center gap-2 ml-1">
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="逆时针旋转 45°" @click="rotateFurniture(-45)"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_left</span>
        </button>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="顺时针旋转 45°" @click="rotateFurniture(45)"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_right</span>
        </button>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>宽</span>
          <input v-model.number="selectedFurniture.w" type="range" min="20" max="300" step="5" class="w-16 accent-primary cursor-pointer" :aria-label="'家具宽度 ' + selectedFurniture.w" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>深</span>
          <input v-model.number="selectedFurniture.d" type="range" min="20" max="300" step="5" class="w-16 accent-primary cursor-pointer" :aria-label="'家具深度 ' + selectedFurniture.d" />
        </label>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-error hover:border-error/50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40"
          title="删除家具" @click="deleteSelectedFurniture"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
        </button>
      </div>

      <!-- 选中墙体的编辑工具：墙高 / 墙厚 / 删除 -->
      <div v-if="editMode && !tool && selectedWall" class="flex items-center gap-3 ml-1">
        <span class="text-[11px] font-body text-info font-medium">墙体</span>
        <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">height</span>
          <span>墙高</span>
          <input v-model.number="selectedWall.h" type="range" min="1.5" max="5" step="0.05" class="w-20 accent-primary cursor-pointer" :aria-label="'墙高 ' + (selectedWall.h || 2.8).toFixed(2) + ' 米'" />
          <span class="w-11 tabular-nums">{{ (selectedWall.h || 2.8).toFixed(2) }}m</span>
        </label>
        <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
          <span class="material-symbols-outlined text-sm" aria-hidden="true">width_normal</span>
          <span>墙厚</span>
          <input v-model.number="selectedWall.t" type="range" min="0.04" max="0.4" step="0.01" class="w-20 accent-primary cursor-pointer" :aria-label="'墙厚 ' + ((selectedWall.t || 0.12) * 100).toFixed(0) + ' 厘米'" />
          <span class="w-11 tabular-nums">{{ ((selectedWall.t || 0.12) * 100).toFixed(0) }}cm</span>
        </label>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-error hover:border-error/50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40"
          title="删除墙体" @click="deleteSelectedWall"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
        </button>
      </div>

      <!-- 选中房间的编辑工具：改名 / 颜色 / 地板 / 删除 -->
      <div v-if="editMode && !tool && selectedRoom" class="flex items-center gap-3 ml-1 flex-wrap">
        <span class="text-[11px] font-body text-info font-medium">房间</span>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>名称</span>
          <input v-model="selectedRoom.name" type="text" class="w-24 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="房间名称" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>标记色</span>
          <input v-model="selectedRoom.color" type="color" class="w-6 h-6 rounded cursor-pointer" aria-label="房间标记颜色" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>地板色</span>
          <input v-model="selectedRoom.floorColor" type="color" class="w-6 h-6 rounded cursor-pointer" aria-label="地板颜色" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>地板纹理</span>
          <UiSelect v-model="selectedRoom.floorTexture" :options="floorTextureOptions" aria-label="地板纹理" />
        </label>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="从墙自动生成房间轮廓" @click="fillRoomFromWalls"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">auto_fix_high</span>
          <span>墙填充</span>
        </button>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-error hover:border-error/50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40"
          title="删除房间" @click="deleteSelectedRoom"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
        </button>
      </div>

      <!-- 画布设置（编辑态始终可见） -->
      <div v-if="editMode && !tool" class="flex items-center gap-3 ml-1 flex-wrap">
        <span class="text-[11px] font-body font-medium text-muted">画布</span>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>宽</span>
          <input v-model.number="doc.canvas.w" type="number" min="400" max="4000" step="10" class="w-14 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="画布宽度" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>高</span>
          <input v-model.number="doc.canvas.h" type="number" min="300" max="3000" step="10" class="w-14 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="画布高度" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>网格</span>
          <input v-model.number="doc.canvas.grid" type="number" min="5" max="100" step="5" class="w-12 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="网格大小" />
        </label>
      </div>

      <!-- 地板编辑（有地板或选中时显示） -->
      <div v-if="editMode && !tool && (floor.floorPoly || selectedFloorId)" class="flex items-center gap-3 ml-1 flex-wrap">
        <span class="text-[11px] font-body font-medium" style="color:#B08AD9">地板</span>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>颜色</span>
          <input v-model="floor.floorColor" type="color" class="w-6 h-6 rounded cursor-pointer" aria-label="地板颜色" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>纹理</span>
          <UiSelect v-model="floor.floorTexture" :options="floorTextureOptions" aria-label="地板纹理" />
        </label>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
          title="重新绘制地板轮廓" @click="tool = 'floor'"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">draw</span>
          <span>重画</span>
        </button>
        <button
          class="flex items-center gap-0.5 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-error hover:border-error/50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40"
          title="删除地板" @click="floor.floorPoly = null; selectedFloorId = ''"
        >
          <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
          <span>删除</span>
        </button>
      </div>

      <!-- 墙面编辑（编辑态显示，3D 材质实时生效） -->
      <div v-if="editMode && !tool" class="flex items-center gap-3 ml-1 flex-wrap">
        <span class="text-[11px] font-body font-medium" style="color:#6BA3D9">墙面</span>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>颜色</span>
          <input v-model="floor.wallColor" type="color" class="w-6 h-6 rounded cursor-pointer" aria-label="墙面颜色" />
        </label>
        <label class="flex items-center gap-1 text-[11px] font-body text-muted">
          <span>材质</span>
          <UiSelect v-model="floor.wallTexture" :options="wallTextureOptions" aria-label="墙面材质" />
        </label>
        <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
          <span>透明度</span>
          <input v-model.number="floor.wallOpacity" type="range" min="0.08" max="1" step="0.02" class="w-20 accent-primary cursor-pointer" :aria-label="'墙体不透明度 ' + Math.round(floor.wallOpacity * 100) + '%'" />
          <span class="w-8 tabular-nums">{{ Math.round(floor.wallOpacity * 100) }}%</span>
        </label>
      </div>

    </div>

    <div class="flex flex-1 min-h-0 flex-col lg:flex-row">
      <!-- 画布区 -->
      <section class="flex-1 min-w-0 flex flex-col min-h-0">
        <div class="flex-1 min-h-0 relative p-3 sm:p-4">
          <div class="relative w-full h-full min-h-[16rem]" @mouseenter="hintVisible = true" @mouseleave="hintVisible = false">
            <!-- 3D 画布：既用于展示也用于编辑（墙/房间/门窗/家具/设备均在 3D 中操作） -->
            <FloorplanCanvas3D
              ref="canvas3d"
              :canvas="doc.canvas" :floor="floor" :items="items"
              :light-states="lightStates"
              :edit-mode="editMode" :tool="tool"
              :selected-furniture-id="selectedFurnitureId"
              @device-click="onDeviceClick" @device-moved="onDeviceMoved"
              @room-click="onRoomClick" @blank-click="onBlankClick"
              @wall-done="onWallDone" @room-done="onRoomDone" @floor-done="onFloorDone" @opening-place="onOpeningPlace"
              @furniture-click="onFurnitureClick" @furniture-moved="onFurnitureMoved"
              @wall-click="onWallClick" @wall-moved="onWallMoved" @room-moved="onRoomMoved"
              @edit-begin="pushHistory"
              @floor-click="onFloorClick" @floor-moved="onFloorMoved"
              @light-place="onLightPlace" @light-click="onLightClick" @light-moved="onLightMoved"
              @marquee-select="onMarqueeSelect" @context-menu="openContextMenu"
              @furniture-parts="onFurnitureParts"
            />

            <!-- 房间高亮浮层 -->
            <button
              v-if="selectedRoom && !editMode"
              class="absolute bottom-3 left-3 bg-background/90 backdrop-blur-sm border border-border rounded-xl px-4 py-2.5 flex items-center gap-3 shadow-xl hover:border-primary/50 transition-colors text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              @click="openRoomDevices"
            >
              <span class="material-symbols-outlined text-primary" aria-hidden="true">meeting_room</span>
              <span>
                <span class="block text-on-surface text-sm font-headline font-semibold leading-tight">{{ selectedRoom.name }}</span>
                <span class="block text-muted text-[11px] font-body">{{ roomDetail }}</span>
              </span>
            </button>

            <!-- 编辑工具提示（悬浮式）：绝对定位浮在画布上，不占排版空间；pointer-events-none
                 不拦截任何画布交互；光标悬停/停留在画布时淡入，移出画布淡出 -->
            <div
              v-if="editMode"
              class="absolute bottom-3 left-1/2 -translate-x-1/2 z-20 pointer-events-none flex items-center gap-1 rounded-full border border-border bg-background/90 backdrop-blur-sm px-3 py-1.5 shadow-lg transition-opacity duration-300"
              :class="hintVisible ? 'opacity-100' : 'opacity-0'"
              aria-live="polite"
            >
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">info</span>
              <span class="text-[11px] font-body text-info whitespace-nowrap">{{ toolHint }}</span>
            </div>
          </div>
        </div>

        <!-- 移动端：底部横向滚动设备胶囊条（按房间分组） -->
        <div v-if="mobileGroups.length" class="lg:hidden border-t border-border px-3 py-2 flex gap-4 overflow-x-auto overscroll-x-contain" role="list" aria-label="当前楼层设备">
          <div v-for="g in mobileGroups" :key="g.label" class="shrink-0" role="listitem">
            <p class="text-[10px] font-body text-muted mb-1">{{ g.label }}</p>
            <div class="flex gap-1.5">
              <button
                v-for="row in g.rows" :key="row.id"
                class="flex items-center gap-1.5 rounded-full border px-2.5 py-1.5 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="row.on ? 'border-primary/40 bg-primary/10' : 'border-border bg-surface-alt'"
                @click="openMore(row._entity)"
              >
                <span class="material-symbols-outlined text-sm" :class="row.on ? 'text-primary' : 'text-muted'" aria-hidden="true">{{ row.icon }}</span>
                <span class="text-[11px] font-body max-w-16 truncate" :class="row.on ? 'text-on-surface' : 'text-muted'">{{ row.name }}</span>
              </button>
            </div>
          </div>
        </div>

        <!-- 图例（桌面） -->
        <div class="hidden lg:flex flex-wrap items-center gap-4 px-4 py-2.5 border-t border-border bg-background/50">
          <span class="text-muted text-xs font-body">设备状态：</span>
          <span class="flex items-center gap-2 text-muted text-xs font-body"><span class="w-3.5 h-3.5 rounded-full border border-primary/70 bg-primary/25 shadow-[0_0_6px] shadow-primary/40"></span>开启</span>
          <span class="flex items-center gap-2 text-muted text-xs font-body"><span class="w-3.5 h-3.5 rounded-full border border-border bg-surface-alt"></span>关闭</span>
          <span class="ml-auto text-muted text-xs font-body">本层 {{ floor.devices.length }} 台设备</span>
        </div>
      </section>

      <!-- 编辑态：渲染/材质面板（画布本身即 3D，不再并排第二块预览） -->
      <section v-if="editMode" class="hidden lg:flex w-[22rem] shrink-0 flex-col min-h-0 border-l border-border">
        <!-- 渲染/材质面板 -->
        <div class="flex-1 min-h-0 border-border bg-background/50 p-3 space-y-4 overflow-y-auto overscroll-contain" @focusin.capture="pushHistory">
          <!-- 光照 / 阴影 -->
          <fieldset>
            <legend class="flex items-center gap-1.5 text-xs font-body font-semibold text-on-surface mb-2">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">light_mode</span>渲染设置
            </legend>
            <!-- 场景光照预设：一键切换白天/黄昏/夜晚 -->
            <div class="flex items-center gap-1 mb-2.5" role="group" aria-label="光照场景预设">
              <button v-for="p in LIGHT_PRESETS" :key="p.key" type="button"
                class="flex items-center gap-1 px-2 py-1 rounded-full border text-[11px] font-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="lightPresetKey === p.key ? 'border-info/60 bg-info/10 text-info' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                @click="applyLightPreset(p)">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ p.icon }}</span>
                <span>{{ p.name }}</span>
              </button>
            </div>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
              <span class="w-11">环境光</span>
              <input v-model.number="floor.lighting.ambient" type="range" min="0" max="6" step="0.1" class="flex-1 accent-primary cursor-pointer" :aria-label="'环境光强度 ' + floor.lighting.ambient" />
              <span class="w-8 tabular-nums">{{ floor.lighting.ambient.toFixed(1) }}</span>
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">平行光</span>
              <input v-model.number="floor.lighting.dir" type="range" min="0" max="8" step="0.1" class="flex-1 accent-primary cursor-pointer" :aria-label="'平行光强度 ' + floor.lighting.dir" />
              <span class="w-8 tabular-nums">{{ floor.lighting.dir.toFixed(1) }}</span>
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">环境光色</span>
              <input v-model="floor.lighting.color" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="环境光颜色" />
            </label>
            <label class="flex items-center gap-2 text-[11px] font-body text-muted mt-2 cursor-pointer">
              <input v-model="floor.lighting.shadow" type="checkbox" class="accent-primary" />
              <span>阴影</span>
            </label>
            <details class="mt-2 rounded-lg bg-surface-alt/60 px-2.5 py-2">
              <summary class="cursor-pointer select-none text-xs font-body font-medium text-on-surface">高级光照 · 反射与方向</summary>
              <label class="flex items-center gap-2 text-xs font-body text-muted mt-2">
                <span class="w-12 shrink-0">环境反射</span>
                <input v-model.number="floor.lighting.environment" type="range" min="0" max="1.5" step="0.05" class="flex-1 accent-primary cursor-pointer" :aria-label="'环境反射强度 ' + floor.lighting.environment.toFixed(2)" />
                <span class="w-10 text-right tabular-nums">{{ floor.lighting.environment.toFixed(2) }}</span>
              </label>
              <label class="flex items-center gap-2 text-xs font-body text-muted mt-2">
                <span class="w-12 shrink-0">背景色</span>
                <input v-model="floor.lighting.backgroundColor" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="3D 预览背景颜色" />
                <span class="text-[10px]">只改变 3D 预览背景</span>
              </label>
              <label class="flex items-center gap-2 text-xs font-body text-muted mt-2">
                <span class="w-12 shrink-0">光线方向</span>
                <input v-model.number="floor.lighting.azimuth" type="range" min="0" max="359" step="1" class="flex-1 accent-primary cursor-pointer" :aria-label="'光线方向 ' + floor.lighting.azimuth + ' 度'" />
                <span class="w-10 text-right tabular-nums">{{ floor.lighting.azimuth }}°</span>
              </label>
              <label class="flex items-center gap-2 text-xs font-body text-muted mt-1.5">
                <span class="w-12 shrink-0">太阳高度</span>
                <input v-model.number="floor.lighting.elevation" type="range" min="12" max="80" step="1" class="flex-1 accent-primary cursor-pointer" :aria-label="'太阳高度 ' + floor.lighting.elevation + ' 度'" />
                <span class="w-10 text-right tabular-nums">{{ floor.lighting.elevation }}°</span>
              </label>
            </details>
          </fieldset>

          <!-- 选中家具的材质设置 -->
          <fieldset v-if="selectedFurniture">
            <legend class="flex items-center gap-1.5 text-xs font-body font-semibold text-on-surface mb-2">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">palette</span>家具材质 · {{ selectedFurniture.name }}
            </legend>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
              <span class="w-11">颜色</span>
              <input v-model="selectedFurniture.color" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="家具颜色" />
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">离地</span>
              <input v-model.number="selectedFurniture.elev" type="range" min="0" max="300" step="1" class="flex-1 accent-primary cursor-pointer" :aria-label="'离地高度 ' + (selectedFurniture.elev || 0) + ' 厘米'" />
              <span class="w-11 text-right tabular-nums">{{ selectedFurniture.elev || 0 }}cm</span>
            </label>
            <div class="flex items-center gap-1 mt-1">
              <button v-for="p in ELEV_PRESETS" :key="p.value" type="button"
                class="px-1.5 py-0.5 rounded-md border border-border bg-surface-alt text-[10px] font-body text-muted hover:text-on-surface hover:border-primary/40 transition-colors"
                :class="(selectedFurniture.elev || 0) === p.value ? 'border-primary/50 text-primary' : ''"
                @click="selectedFurniture.elev = p.value">{{ p.label }}</button>
            </div>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">旋转</span>
              <input v-model.number="selectedFurniture.rotation" type="range" min="0" max="359" step="1" class="flex-1 accent-primary cursor-pointer" :aria-label="'旋转角度 ' + Math.round(selectedFurniture.rotation || 0) + ' 度'" />
              <span class="w-9 text-right tabular-nums">{{ Math.round(selectedFurniture.rotation || 0) }}°</span>
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">金属度</span>
              <input v-model.number="selectedFurniture.metalness" type="range" min="0" max="1" step="0.01" class="flex-1 accent-primary cursor-pointer" :aria-label="'金属度 ' + selectedFurniture.metalness" />
              <span class="w-8 tabular-nums">{{ selectedFurniture.metalness.toFixed(2) }}</span>
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">粗糙度</span>
              <input v-model.number="selectedFurniture.roughness" type="range" min="0" max="1" step="0.01" class="flex-1 accent-primary cursor-pointer" :aria-label="'粗糙度 ' + selectedFurniture.roughness" />
              <span class="w-8 tabular-nums">{{ selectedFurniture.roughness.toFixed(2) }}</span>
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">材质</span>
              <UiSelect v-model="selectedFurniture.texture" :options="furnitureTextureOptions" class="flex-1" aria-label="纹理预设" />
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-2">
              <span class="w-11">模型动作</span>
              <UiSelect v-model="selectedFurniture.animation" :options="animationOptions" class="flex-1" aria-label="模型动作预设" />
            </label>
            <p class="text-[11px] leading-relaxed text-muted mt-1.5">动作会随户型保存；点击画布右上角的播放按钮查看。选中家具后可拖动上方圆环旋转，或在此精调角度。</p>
            <!-- 分部位材质：3D 预览回传可用部位（手作模型按部件、外部模型按网格），逐部位覆盖纹理与颜色 -->
            <div v-if="selectedFurnitureParts.length" class="mt-2 rounded-lg bg-surface-alt/60 px-2.5 py-2">
              <div class="flex items-center justify-between">
                <p class="text-[11px] font-body font-medium text-on-surface">分部位材质</p>
                <button v-if="hasFurniturePartOverrides" type="button" class="text-[10px] font-body text-muted hover:text-on-surface transition-colors" @click="resetFurnitureParts">全部复位</button>
              </div>
              <div v-for="p in selectedFurnitureParts" :key="p.key" class="flex items-center gap-1.5 mt-1.5">
                <span class="w-16 shrink-0 truncate text-[11px] font-body text-muted" :title="p.label">{{ p.label }}</span>
                <UiSelect :model-value="furniturePartTexture(p.key)" :options="furnitureTextureOptions" class="flex-1 min-w-0" :aria-label="p.label + ' 材质'" @update:model-value="setFurniturePartTexture(p.key, $event)" />
                <input :value="furniturePartColor(p.key)" type="color" class="w-7 h-6 shrink-0 rounded cursor-pointer"
                  :aria-label="p.label + ' 颜色'" @input="setFurniturePartColor(p.key, $event.target.value)" />
                <button type="button" class="shrink-0 w-6 h-6 flex items-center justify-center rounded-md text-faint hover:text-on-surface transition-colors"
                  :title="'复位 ' + p.label" :aria-label="'复位 ' + p.label" @click="resetFurniturePart(p.key)">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">restart_alt</span>
                </button>
              </div>
              <p class="text-[10px] leading-relaxed text-muted mt-1.5">「默认设计材质」表示该部位沿用整体材质。</p>
            </div>
            <p class="text-[10px] leading-relaxed text-muted mt-2">目录家具优先使用随包材质模型；其他类型使用手作模型。可替换 glTF 或 OBJ 路径。</p>
            <div v-if="selectedFurniture.model" class="mt-1 space-y-1.5">
              <label v-if="selectedFurniture.model.gltf !== undefined" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11">glTF 模型</span>
                <input v-model="selectedFurniture.model.gltf" type="text" class="flex-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/custom/model.gltf" aria-label="glTF 模型路径" />
              </label>
              <label v-else class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11">OBJ 覆盖</span>
                <input v-model="selectedFurniture.model.obj" type="text" class="flex-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/custom/model.obj" aria-label="OBJ 模型路径" />
              </label>
              <label v-if="selectedFurniture.model.mtl" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11">MTL</span>
                <input v-model="selectedFurniture.model.mtl" type="text" class="flex-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/…/x.mtl" aria-label="MTL 材质路径" />
              </label>
            </div>
          </fieldset>
          <!-- 选中房间的材质设置（房间地板独立铺装） -->
          <fieldset v-if="selectedRoom">
            <legend class="flex items-center gap-1.5 text-xs font-body font-semibold text-on-surface mb-2">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">door_front</span>房间材质 · {{ selectedRoom.name }}
            </legend>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
              <span class="w-11">名称</span>
              <input v-model="selectedRoom.name" type="text" class="flex-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="房间名称" />
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">地板色</span>
              <input v-model="selectedRoom.floorColor" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="房间地板颜色" />
            </label>
            <label class="flex items-center gap-1.5 text-[11px] font-body text-muted mt-1.5">
              <span class="w-11">地板</span>
              <UiSelect v-model="selectedRoom.floorTexture" :options="floorTextureOptions" class="flex-1" aria-label="房间地板材质" />
            </label>
          </fieldset>
        </div>
      </section>
      <section class="hidden lg:flex lg:w-2/5 xl:w-[36%] flex-col border-l border-border min-h-0 bg-background/20">
        <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain p-4">
          <template v-if="!editMode">
            <div class="flex items-center justify-between mb-3">
              <div class="min-w-0">
                <h2 class="font-headline text-lg font-bold text-on-background truncate">{{ floor.name }} · 设备</h2>
                <p class="text-muted text-xs font-body mt-0.5">{{ rows.length ? `${rows.length} 台设备` : '编辑模式下拖入设备' }}</p>
              </div>
            </div>
            <template v-if="rows.length">
              <div v-for="g in panelGroups" :key="g.label" class="mb-4">
                <div class="flex items-center gap-2 mb-2">
                  <div class="w-1 h-4 rounded-full bg-primary/70"></div>
                  <h2 class="font-body text-sm font-semibold text-on-surface truncate">{{ g.label }}</h2>
                  <span class="ml-auto text-[10px] font-body text-muted bg-surface-alt px-2 py-0.5 rounded-full border border-border">{{ g.rows.length }}</span>
                </div>
                <ControlRow
                  v-for="row in g.rows" :key="row.id"
                  :device="row" :model-value="row.on"
                  @update:model-value="onRowToggle(row, $event)"
                />
              </div>
            </template>
            <p v-else class="text-muted text-xs font-body py-6 text-center">
              本楼层还没有放置设备<template v-if="canEdit">，点上方「编辑」开始布置</template>
            </p>
          </template>

          <!-- 编辑态：设备 / 家具拖放面板 -->
          <template v-else>
            <h2 class="font-headline text-lg font-bold text-on-background mb-2">添加</h2>
            <div class="flex rounded-lg border border-border overflow-hidden mb-3" role="tablist" aria-label="添加类型">
              <button
                class="flex-1 py-1.5 text-xs font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="paletteTab === 'device' ? 'bg-primary text-on-primary' : 'bg-surface-alt text-muted hover:text-on-surface'"
                role="tab" :aria-selected="paletteTab === 'device'" @click="paletteTab = 'device'"
              >设备</button>
              <button
                class="flex-1 py-1.5 text-xs font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="paletteTab === 'furniture' ? 'bg-primary text-on-primary' : 'bg-surface-alt text-muted hover:text-on-surface'"
                role="tab" :aria-selected="paletteTab === 'furniture'" @click="paletteTab = 'furniture'"
              >家具</button>
            </div>
            <DevicePalette v-if="paletteTab === 'device'" @drag-start="onPaletteDragStart" @add="onPaletteAdd" />
            <FurniturePalette v-else @drag-start="onFurnitureDragStart" @add="onFurnitureAdd" />
          </template>
        </div>
      </section>
    </div>

    <!-- 拖放幽灵元素（跟随指针） -->
    <div
      v-if="paletteDrag"
      class="fixed z-[80] pointer-events-none -translate-x-1/2 -translate-y-1/2 flex items-center gap-1.5 rounded-full border border-primary/60 bg-background/90 px-3 py-1.5 shadow-xl"
      :style="{ left: paletteDrag.x + 'px', top: paletteDrag.y + 'px' }"
      aria-hidden="true"
    >
      <span class="material-symbols-outlined text-primary text-base">{{ paletteDrag.glyph }}</span>
      <span class="text-xs font-body text-on-surface max-w-24 truncate">{{ paletteDrag.name }}</span>
    </div>

    <!-- 家具拖放幽灵元素（跟随指针） -->
    <div
      v-if="furnitureDrag"
      class="fixed z-[80] pointer-events-none -translate-x-1/2 -translate-y-1/2 flex items-center gap-1.5 rounded-full border border-info/60 bg-background/90 px-3 py-1.5 shadow-xl"
      :style="{ left: furnitureDrag.x + 'px', top: furnitureDrag.y + 'px' }"
      aria-hidden="true"
    >
      <span class="material-symbols-outlined text-info text-base">{{ furnitureDrag.item.icon }}</span>
      <span class="text-xs font-body text-on-surface max-w-24 truncate">{{ furnitureDrag.item.name }}</span>
    </div>

    <!-- 设备设置弹窗（编辑态） -->
    <DeviceSettingsDialog
      v-if="settingsDev"
      :device="settingsDev" :entity="settingsEntity" :name="settingsName"
      @close="selectedId = ''" @delete="deleteSelected"
    />

    <!-- 设备控制弹窗（查看态，复用「更多信息」面板） -->
    <EntityMoreInfo v-if="moreEntity" :entity="moreEntity" @close="moreEntityId = ''" />

    <!-- 多选浮动操作条 -->
    <div
      v-if="editMode && multiKeys.length >= 2"
      class="fixed bottom-5 left-1/2 -translate-x-1/2 z-30 flex items-center gap-1 rounded-full border border-border bg-surface/95 backdrop-blur shadow-xl pl-4 pr-1.5 py-1.5 text-sm"
    >
      <span class="text-muted mr-1">已选 {{ multiKeys.length }} 项</span>
      <button class="flex items-center gap-1.5 rounded-full px-3 py-1 text-on-surface hover:bg-surface-alt focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40" @click="duplicateMulti">
        <span class="material-symbols-outlined text-base" aria-hidden="true">content_copy</span>复制
      </button>
      <button class="flex items-center gap-1.5 rounded-full px-3 py-1 text-error hover:bg-error/10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-error/40" @click="deleteMulti">
        <span class="material-symbols-outlined text-base" aria-hidden="true">delete</span>删除
      </button>
      <button class="w-7 h-7 flex items-center justify-center rounded-full text-muted hover:text-on-surface hover:bg-surface-alt" aria-label="取消选择" @click="multiKeys = []">
        <span class="material-symbols-outlined text-base" aria-hidden="true">close</span>
      </button>
    </div>

    <!-- 右键上下文菜单 -->
    <template v-if="contextMenu">
      <div class="fixed inset-0 z-40" @click="closeContextMenu" @contextmenu.prevent="closeContextMenu"></div>
      <div
        role="menu"
        class="fixed z-50 min-w-44 rounded-xl border border-border bg-surface shadow-2xl py-1.5 text-sm"
        :style="contextMenuStyle"
      >
        <button role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-muted hover:text-on-surface hover:bg-surface-alt disabled:opacity-40" :disabled="!canUndo" @click="ctxUndo">
          <span class="material-symbols-outlined text-base" aria-hidden="true">undo</span>撤销
        </button>
        <button role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-muted hover:text-on-surface hover:bg-surface-alt disabled:opacity-40" :disabled="!canRedo" @click="ctxRedo">
          <span class="material-symbols-outlined text-base" aria-hidden="true">redo</span>重做
        </button>
        <div class="my-1 border-t border-border"></div>
        <button v-if="contextMenu.key || multiKeys.length" role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-error hover:bg-error/10" @click="ctxDelete">
          <span class="material-symbols-outlined text-base" aria-hidden="true">delete</span>删除
        </button>
        <button
          v-if="multiKeys.length >= 2 || ['furniture','wall'].includes((contextMenu.key||'').split(':')[0])"
          role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-on-surface hover:bg-surface-alt" @click="ctxDuplicate"
        >
          <span class="material-symbols-outlined text-base" aria-hidden="true">content_copy</span>复制
        </button>
        <button role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-on-surface hover:bg-surface-alt" @click="ctxSelectAll">
          <span class="material-symbols-outlined text-base" aria-hidden="true">select_all</span>全选
        </button>
        <div class="my-1 border-t border-border"></div>
        <button role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-on-surface hover:bg-surface-alt" @click="ctxFitView">
          <span class="material-symbols-outlined text-base" aria-hidden="true">fit_screen</span>适应视图
        </button>
      </div>
    </template>
  </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import FloorplanCanvas3D from '@/components/floorplan/FloorplanCanvas3D.vue'
import FloorplanToolbar from '@/components/floorplan/FloorplanToolbar.vue'
import DevicePalette from '@/components/floorplan/DevicePalette.vue'
import FurniturePalette from '@/components/floorplan/FurniturePalette.vue'
import DeviceSettingsDialog from '@/components/floorplan/DeviceSettingsDialog.vue'
import ControlRow from '@/components/ControlRow.vue'
import EntityMoreInfo from '@/components/EntityMoreInfo.vue'
import UiSelect from '@/components/ui/UiSelect.vue'
import { diveActive, diveFrom, diveExit, setDiveStage, diveStage } from '@/store'
import { isApk } from '@/utils/serverConfig'
import { orientation } from '@/utils/orientation'
import { DIVE_CONFIG, EASE_OUT_CUBIC_CSS } from '@/utils/diveTimeline'
import api from '@/api'
import { store, entityStates, entityList, registryDevices, loadRegistry, openDeviceDrawer, requestEntityRefresh } from '@/store'
import { getPrefs, putPrefs } from '@/utils/prefs'
import { isOn, iconFor, domainGlyph, attr, numVal } from '@/utils/entities'
import { parseDoc, defaultFloor, placementFromDevice, snap, clamp, uid, snapWallPts, furnitureFromCatalog, OPENING_CHOICES, LIGHT_TYPE_PRESETS, TEXTURE_PRESETS, FLOOR_TEXTURE_PRESETS, WALL_TEXTURE_PRESETS, ANIMATION_PRESETS } from '@/utils/floorplanDoc'
import { toast } from '@/utils/browserCommands'

// ================= 文档 =================
// APK 横屏：底栏改为右侧竖栏，不再占用底部高度，画布只需让出顶部工具条，
// 否则沿用竖屏的 12rem 预留会在矮视口下把画布压成溢出屏幕的高块。
const apkLandscape = computed(() => isApk && orientation.landscape)
// 纹理/材质下拉选项（key 为字符串，直接作为 UiSelect 的 value）
const floorTextureOptions = FLOOR_TEXTURE_PRESETS.map((t) => ({ label: t.name, value: t.key }))
const wallTextureOptions = WALL_TEXTURE_PRESETS.map((t) => ({ label: t.name, value: t.key }))
const furnitureTextureOptions = TEXTURE_PRESETS.map((t) => ({ label: t.name, value: t.key }))
// 家具离地高度快捷档位（厘米）：落地 / 台面高度 / 吊装高度
const ELEV_PRESETS = [
  { label: '落地', value: 0 },
  { label: '台面 75', value: 75 },
  { label: '吊装 180', value: 180 },
]
const animationOptions = ANIMATION_PRESETS.map((t) => ({ label: t.name, value: t.key }))
const lightTypeOptions = LIGHT_TYPE_PRESETS.map((t) => ({ label: t.name, value: t.key }))
const doc = reactive(parseDoc(null))
const floorIdx = ref(0)
const floor = computed(() => doc.floors[clamp(floorIdx.value, 0, doc.floors.length - 1)])

// ================= 模式状态机 =================
const editMode = ref(false)
const tool = ref('')                         // wall | room | floor | light | door | window
const selectedId = ref('')                   // 编辑态选中设备
const selectedRoomId = ref('')               // 查看态高亮房间
const canvas3d = ref(null)
const wallH = ref(2.8)                        // 画墙默认墙高（米）
const wallT = ref(0.12)                       // 画墙默认墙厚（米）
const paletteTab = ref('device')              // 编辑侧栏：device | furniture
const selectedFurnitureId = ref('')           // 编辑态选中家具
const selectedLightId = ref('')                // 编辑态选中灯光
const selectedWallId = ref('')                // 编辑态选中墙体
const selectedFloorId = ref('')               // 编辑态选中地板轮廓
const multiKeys = ref([])                     // 框选/多选对象键集合（≥2 时整组操作）
const contextMenu = ref(null)                 // 右键菜单 {x, y, key}
const contextMenuStyle = computed(() => {
  if (!contextMenu.value) return {}
  const x = Math.min(contextMenu.value.x, window.innerWidth - 180)
  const y = Math.min(contextMenu.value.y, window.innerHeight - 240)
  return { left: x + 'px', top: y + 'px' }
})
// 切换楼层：多选/右键菜单只在当前楼层有效
watch(floorIdx, () => { multiKeys.value = []; contextMenu.value = null })

const toolHint = computed(() => {
  switch (tool.value) {
    case 'wall': return '在地面单击落点画墙，回车 / 双击 / 点回起点结束'
    case 'room': return '在地面单击落点围合房间，双击或点回起点闭合'
    case 'door': return '单击墙面放置门'
    case 'window': return '单击墙面放置窗'
    case 'floor': return '在地面单击落点画地板轮廓，双击或点回起点闭合'
    case 'light': return '单击地面放置灯光，选中后可调整亮度、范围与高度'
    default: return '拖动家具/设备/墙体/房间移动，拖动家具上方圆环旋转；Shift 多选，右键更多操作'
  }
})

// 编辑提示可见性：光标悬停/停留在画布上才显示（悬浮式，见模板画布容器内的浮层）
const hintVisible = ref(false)

// 编辑能力门槛：粗指针（触屏）或窄屏禁用编辑
function computeCanEdit() {
  return !(window.matchMedia('(pointer: coarse)').matches || window.innerWidth < 768)
}
const canEdit = ref(computeCanEdit())
function onResize() {
  canEdit.value = computeCanEdit()
  if (!canEdit.value && editMode.value) toggleEdit()
}

function setTool(value) {
  tool.value = value
  if (editMode.value) clearSelection()
}
function toggleEdit() {
  editMode.value = !editMode.value
  tool.value = ''
  clearSelection()
  hintVisible.value = false               // 重置悬浮提示：下次进入编辑待光标悬停画布再显示
}

// ================= 历史：撤销 / 重做（统一文档快照栈） =================
const HISTORY_LIMIT = 30
const histPast = ref([])
const histFuture = ref([])
const canUndo = computed(() => histPast.value.length > 0)
const canRedo = computed(() => histFuture.value.length > 0)

// 在任何结构修改「之前」调用：保存当前状态；与栈顶相同则跳过（如焦点移动未改动）
function pushHistory() {
  const snap = JSON.stringify(doc)
  const top = histPast.value[histPast.value.length - 1]
  if (top === snap) return
  histPast.value.push(snap)
  if (histPast.value.length > HISTORY_LIMIT) histPast.value.shift()
  histFuture.value = []
}
function restoreSnapshot(snap) {
  const parsed = JSON.parse(snap)
  if (parsed.canvas) doc.canvas = parsed.canvas
  if (Array.isArray(parsed.floors)) doc.floors = parsed.floors
  floorIdx.value = clamp(floorIdx.value, 0, doc.floors.length - 1)
}
function undo() {
  if (!histPast.value.length) return
  histFuture.value.push(JSON.stringify(doc))
  restoreSnapshot(histPast.value.pop())
}
function redo() {
  if (!histFuture.value.length) return
  histPast.value.push(JSON.stringify(doc))
  restoreSnapshot(histFuture.value.pop())
}

// ================= 持久化 =================
const saveState = ref('idle') // idle | saving | saved | error
let saveTimer = null
let loaded = false

async function loadDoc() {
  try {
    const { data } = await getPrefs()
    const parsed = parseDoc(data?.floorplan_doc || '')
    Object.assign(doc, parsed)
    floorIdx.value = 0
  } catch { /* 后端离线：用默认文档 */ }
  loaded = true
}

// 文档任意变化 → 800ms 防抖保存
watch(doc, () => {
  if (!loaded) return
  if (saveTimer) clearTimeout(saveTimer)
  saveState.value = 'saving'
  saveTimer = setTimeout(() => { saveTimer = null; saveNow() }, 800)
}, { deep: true })

// 手动保存：立即落盘并给出状态反馈
async function saveNow() {
  if (saveTimer) { clearTimeout(saveTimer); saveTimer = null }
  saveState.value = 'saving'
  try {
    await putPrefs({ floorplan_doc: JSON.stringify(doc) })
    saveState.value = 'saved'
  } catch {
    saveState.value = 'error'
    toast('户型图保存失败，请检查后端连接')
  }
}

// ================= 设备项（文档放置 × 实时状态） =================
const regById = computed(() => {
  const m = new Map()
  for (const d of registryDevices.value) {
    const id = d.device && d.device.id ? String(d.device.id) : ''
    if (id) m.set(id, d)
  }
  return m
})

const items = computed(() => floor.value.devices.map((dev) => {
  const reg = dev.deviceId ? regById.value.get(dev.deviceId) : null
  const entity = dev.entityId ? entityStates[dev.entityId] : null
  const name = reg?.display_name || entity?.friendly_name || dev.entityId || ''
  return { dev, entity, name }
}))

// 供可布置灯光绑定：合并实体状态表与设备注册表，按 entity_id 去重。
const lightEntityOptions = computed(() => {
  const map = new Map()
  const add = (entity, deviceName = '') => {
    if (!entity?.entity_id || (entity.domain || entity.entity_id.split('.')[0]) !== 'light' || entity.disabled) return
    map.set(entity.entity_id, entity.friendly_name || deviceName || entity.entity_id)
  }
  for (const entity of entityList.value || []) add(entity)
  for (const device of registryDevices.value || []) {
    for (const entity of device.entities || []) add(entity, device.display_name)
  }
  for (const light of floor.value.lights || []) {
    if (light.entityId && !map.has(light.entityId)) {
      const entity = entityStates[light.entityId]
      map.set(light.entityId, entity?.friendly_name || light.entityId)
    }
  }
  return [
    { label: '仅作 3D 灯光', value: '' },
    ...[...map.entries()].sort((a, b) => a[1].localeCompare(b[1], 'zh-CN')).map(([value, name]) => ({ label: `${name} · ${value}`, value })),
  ]
})

// 把 HA 实时状态传给 3D 灯具：开关、亮度和 RGB 颜色直接驱动光照预览。
const lightStates = computed(() => (floor.value.lights || []).map((light) => {
  const entity = light.entityId ? entityStates[light.entityId] : null
  const rgb = entity?.attributes?.rgb_color
  const color = Array.isArray(rgb) && rgb.length >= 3
    ? '#' + rgb.slice(0, 3).map((v) => clamp(Math.round(Number(v) || 0), 0, 255).toString(16).padStart(2, '0')).join('')
    : ''
  const value = Number(entity?.attributes?.brightness)
  return {
    lightId: light.id,
    entityId: light.entityId || '',
    on: entity ? isOn(entity) : true,
    brightness: Number.isFinite(value) ? clamp(value / 255, 0.03, 1) : 1,
    color,
  }
}))

// ================= 查看态：设备列表（按房间分组） =================
function rowFromPlacement(dev) {
  const reg = dev.deviceId ? regById.value.get(dev.deviceId) : null
  const me = dev.entityId ? entityStates[dev.entityId] : null
  if (!reg && !me) return null
  const e = me || (reg?.entities || [])[0]
  if (!e) return null
  const on = isOn(e)
  const dom = e.domain || 'switch'
  const colorCls = dom === 'light' ? 'text-primary' : dom === 'climate' ? 'text-info' : dom === 'cover' ? 'text-warning' : 'text-accent'
  const bg = (colorCls === 'text-primary' ? 'bg-primary/20' : colorCls === 'text-info' ? 'bg-info/20' : colorCls === 'text-warning' ? 'bg-warning/20' : 'bg-accent/20') + ' border-border'
  let value = 0, unit = '%', altText = ''
  if (dom === 'climate') { value = numVal(attr(e, 'temperature')) || 0; unit = '°C' }
  else if (dom === 'switch' || dom === 'plug') { value = numVal(attr(e, 'power')) || 0; unit = 'W' }
  else if (dom === 'cover') { value = numVal(attr(e, 'current_position')) || (on ? 100 : 0) }
  else if (dom === 'light') { value = numVal(attr(e, 'brightness')) || (on ? 100 : 0) }
  else { altText = e.state || '—'; unit = '' }
  return {
    id: dev.id, _entity: e.entity_id, roomId: dev.roomId || '',
    name: reg?.display_name || e.friendly_name || dev.entityId,
    icon: iconFor({ icon: reg?.main_icon || e.icon }, domainGlyph[dom] || 'widgets'),
    color: colorCls, bg, on, value, unit, altText,
  }
}

const rows = computed(() => floor.value.devices.map(rowFromPlacement).filter(Boolean))
const roomLabel = computed(() => {
  const m = new Map()
  for (const r of floor.value.rooms) m.set(r.id, r.name)
  return (id) => m.get(id) || '未分区'
})
function groupRows(list) {
  const m = new Map()
  for (const row of list) {
    const label = roomLabel.value(row.roomId)
    if (!m.has(label)) m.set(label, [])
    m.get(label).push(row)
  }
  return [...m.entries()].map(([label, rs]) => ({ label, rows: rs }))
}
const panelGroups = computed(() => groupRows(rows.value))
const mobileGroups = computed(() => groupRows(rows.value))

// 开关：乐观更新 + 后端 toggle + 兜底刷新
async function onRowToggle(row, val) {
  if (!row?._entity) return
  row.on = !!val
  try {
    await api.toggle(store.activeID, row._entity)
    requestEntityRefresh(400)
  } catch { row.on = !val }
}

// ================= 查看态：设备控制弹窗（复用 EntityMoreInfo） =================
const moreEntityId = ref('')
function findRegistryEntity(id) {
  for (const d of registryDevices.value) {
    const hit = (d.entities || []).find((e) => e.entity_id === id)
    if (hit) return hit
  }
  return null
}
const moreEntity = computed(() => {
  const id = moreEntityId.value
  if (!id) return null
  const reg = findRegistryEntity(id)
  const live = entityStates[id]
  if (!reg && !live) return null
  const attrs = { ...(reg?.attributes || {}), ...(live?.attributes || {}) }
  return {
    entity_id: id,
    domain: reg?.domain || live?.domain || id.split('.')[0],
    friendly_name: attrs.friendly_name || reg?.friendly_name || id,
    icon: reg?.icon || '',
    unit: attrs.unit_of_measurement || reg?.unit || '',
    state: live?.state !== undefined ? live.state : (reg?.state ?? ''),
    attributes: attrs,
  }
})
function openMore(entityId) { if (entityId) moreEntityId.value = entityId }

// ================= 画布事件 =================
function onDeviceClick(dev) {
  if (editMode.value) {
    multiKeys.value = []
    selectedId.value = dev.id; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''; selectedLightId.value = ''; selectedFloorId.value = ''
  }
  else openMore(dev.entityId)
}
function onDeviceMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onRoomClick(r) {
  if (editMode.value) {
    // 编辑态：选中房间以便改名/改色/删除
    multiKeys.value = []
    selectedRoomId.value = r.id
    selectedId.value = ''
    selectedFurnitureId.value = ''
    selectedWallId.value = ''
    selectedFloorId.value = ''
    selectedLightId.value = ''
  } else {
    selectedRoomId.value = selectedRoomId.value === r.id ? '' : r.id
  }
}
function onWallClick(w) {
  multiKeys.value = []
  selectedWallId.value = w.id
  selectedId.value = ''
  selectedRoomId.value = ''
  selectedFurnitureId.value = ''
  selectedFloorId.value = ''
  selectedLightId.value = ''
}
function onWallMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onRoomMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onBlankClick() {
  multiKeys.value = []
  selectedRoomId.value = ''; selectedId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''; selectedFloorId.value = ''; selectedLightId.value = ''
}
function onFloorClick(f) {
  multiKeys.value = []
  selectedFloorId.value = f.id
  selectedId.value = ''; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''
  selectedLightId.value = ''
}
function onFloorMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onLightPlace({ x, y }) {
  pushHistory()
  const light = { id: uid('light'), name: '吊灯', type: 'ceiling', x, y, color: '#ffd59a', intensity: 1, range: 6, height: 2.6, length: 4, rotation: 0, entityId: '', enabled: true }
  floor.value.lights.push(light)
  clearSelection()
  selectedLightId.value = light.id
  tool.value = ''
}
function onLightClick(light) {
  clearSelection()
  selectedLightId.value = light.id
}
function onLightMoved() { /* 位置已写入文档，深监听自动保存 */ }
async function toggleLightEntity(light) {
  if (!light?.entityId) return
  try {
    await api.toggle(store.activeID, light.entityId)
    requestEntityRefresh(350)
  } catch {
    toast('关联灯实体切换失败')
  }
}

// 房间浮层：显示该房间放置的设备数，点击打开设备抽屉（按区域名过滤）
const selectedRoom = computed(() => floor.value.rooms.find((r) => r.id === selectedRoomId.value) || null)

// ---- 光照场景预设（白天 / 黄昏 / 夜晚）：一键写入 lighting，滑块随之联动 ----
const LIGHT_PRESETS = [
  { key: 'day', name: '白天', icon: 'wb_sunny', ambient: 0.82, dir: 2.5, environment: 0.8, color: '#fff1dc', backgroundColor: '#cbc8be', shadow: true, azimuth: 45, elevation: 58 },
  { key: 'dusk', name: '黄昏', icon: 'wb_twilight', ambient: 0.32, dir: 1.15, environment: 0.38, color: '#ff8954', backgroundColor: '#c3aa9b', shadow: true, azimuth: 245, elevation: 24 },
  { key: 'night', name: '夜晚', icon: 'dark_mode', ambient: 0.12, dir: 0.24, environment: 0.14, color: '#91aee8', backgroundColor: '#8290a5', shadow: false, azimuth: 170, elevation: 18 },
]
// 当前参数命中哪个预设（容差内），用于按钮高亮；手动调滑块后自动取消高亮
const lightPresetKey = computed(() => {
  const L = floor.value.lighting
  for (const p of LIGHT_PRESETS) {
    if (Math.abs(L.ambient - p.ambient) < 0.06 && Math.abs(L.dir - p.dir) < 0.06 && Math.abs((L.environment ?? 0.55) - p.environment) < 0.04
      && L.color.toLowerCase() === p.color.toLowerCase()
      && L.backgroundColor.toLowerCase() === p.backgroundColor.toLowerCase() && L.shadow === p.shadow
      && Math.abs((L.azimuth ?? 45) - p.azimuth) < 2 && Math.abs((L.elevation ?? 55) - p.elevation) < 2) return p.key
  }
  return ''
})
function applyLightPreset(p) {
  pushHistory()
  const L = floor.value.lighting
  L.ambient = p.ambient; L.dir = p.dir; L.environment = p.environment; L.color = p.color; L.backgroundColor = p.backgroundColor; L.shadow = p.shadow
  L.azimuth = p.azimuth; L.elevation = p.elevation
}
const selectedWall = computed(() => floor.value.walls.find((w) => w.id === selectedWallId.value) || null)
const selectedLight = computed(() => floor.value.lights.find((light) => light.id === selectedLightId.value) || null)
const selectedLightEntity = computed(() => selectedLight.value?.entityId ? entityStates[selectedLight.value.entityId] || null : null)
const selectedFloor = computed(() => selectedFloorId.value ? floor.value : null)
const roomDetail = computed(() => {
  if (!selectedRoom.value) return ''
  const n = floor.value.devices.filter((d) => d.roomId === selectedRoom.value.id).length
  return n ? `${n} 台设备 · 点击查看` : '点击查看该区域设备'
})
function openRoomDevices() {
  const area = (selectedRoom.value?.area || selectedRoom.value?.name || '').trim()
  if (area) openDeviceDrawer(`area:${area}`)
}

// ================= 编辑：画墙 / 画房间 =================
function onWallDone(pts) {
  // 端点吸附到既有墙的端点/墙段（L/T 连接）并自动闭合
  const snapped = snapWallPts(pts, floor.value.walls, (doc.canvas.grid || 20) / 2)
  if (snapped.length < 2) { tool.value = ''; return }
  pushHistory()
  clearSelection()
  floor.value.walls.push({ id: uid('w'), pts: snapped, h: wallH.value, t: wallT.value })
  tool.value = ''
}
function onRoomDone(poly) {
  const name = window.prompt('房间名称', '房间') || '房间'
  const colors = ['#F5A623', '#5EC4B0', '#6BA3D9', '#E8A84C', '#B08AD9']
  pushHistory()
  clearSelection()
  floor.value.rooms.push({
    id: uid('r'), name, area: name, poly,
    color: colors[floor.value.rooms.length % colors.length],
    floorColor: '', floorTexture: floor.value.floorTexture || 'wood',
  })
  tool.value = ''
}
function onFloorDone(poly) {
  pushHistory()
  clearSelection()
  floor.value.floorPoly = poly
  selectedFloorId.value = floor.value.id
  tool.value = ''
  toast('地板轮廓已设置，可在编辑栏调整材质')
}
function onOpeningPlace({ wallId, offset, kind }) {
  const spec = OPENING_CHOICES.find((o) => o.kind === kind) || { kind, name: '门', width: 90, height: 200 }
  pushHistory()
  clearSelection()
  floor.value.openings.push({
    id: uid('o'), wallId, offset,
    width: spec.width, height: spec.height,
    kind, name: spec.name,
  })
  tool.value = ''
}

// ================= 编辑：设备面板拖放 =================
const paletteDrag = ref(null)
function onPaletteDragStart({ device, x, y }) {
  paletteDrag.value = {
    reg: device, x, y,
    glyph: iconFor({ icon: device.main_icon }, domainGlyph[device.domain] || 'widgets'),
    name: device.display_name || '',
  }
  window.addEventListener('pointermove', onPaletteMove)
  window.addEventListener('pointerup', onPaletteUp, { once: true })
}
function onPaletteMove(e) {
  if (paletteDrag.value) { paletteDrag.value.x = e.clientX; paletteDrag.value.y = e.clientY }
}
function onPaletteUp(e) {
  window.removeEventListener('pointermove', onPaletteMove)
  const drag = paletteDrag.value
  paletteDrag.value = null
  if (!drag) return
  const el = document.elementFromPoint(e.clientX, e.clientY)
  const hitCanvas = el && (el.closest ? el.closest('[data-fp-canvas]') : null)
  if (!hitCanvas || !canvas3d.value) return
  const p = canvas3d.value.clientToPlan(e.clientX, e.clientY)
  if (!p) return
  const grid = doc.canvas.grid || 20
  const x = clamp(snap(p.x, grid), 20, doc.canvas.w - 20)
  const y = clamp(snap(p.y, grid), 20, doc.canvas.h - 20)
  // 同一设备不重复放置
  const devId = drag.reg.device && drag.reg.device.id ? String(drag.reg.device.id) : ''
  if (devId && floor.value.devices.some((d) => d.deviceId === devId)) {
    toast('该设备已在本楼层放置')
    return
  }
  const placement = placementFromDevice(drag.reg, x, y, domainGlyph)
  // 落在房间内则自动归属
  const room = roomAt(x, y)
  if (room) placement.roomId = room.id
  clearSelection()
  floor.value.devices.push(placement)
  selectedId.value = placement.id
}
// 点在多边形内判断（射线法）
function roomAt(x, y) {
  for (const r of floor.value.rooms) {
    const poly = r.poly || []
    let inside = false
    for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
      const [xi, yi] = poly[i], [xj, yj] = poly[j]
      if ((yi > y) !== (yj > y) && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside
    }
    if (inside) return r
  }
  return null
}

// 点击/回车放置：放到画布中央（拖拽的键盘替代方案）
function onPaletteAdd(reg) {
  const grid = doc.canvas.grid || 20
  const x = snap(doc.canvas.w / 2, grid)
  const y = snap(doc.canvas.h / 2, grid)
  const devId = reg.device && reg.device.id ? String(reg.device.id) : ''
  if (devId && floor.value.devices.some((d) => d.deviceId === devId)) {
    toast('该设备已在本楼层放置')
    return
  }
  const placement = placementFromDevice(reg, x, y, domainGlyph)
  const room = roomAt(x, y)
  if (room) placement.roomId = room.id
  clearSelection()
  floor.value.devices.push(placement)
  selectedId.value = placement.id
}

// ================= 编辑：家具面板拖放 / 选中编辑 =================
const furnitureDrag = ref(null)
const selectedFurniture = computed(() => floor.value.furniture.find((f) => f.id === selectedFurnitureId.value) || null)

// 3D 预览回传的可用部位：{ 家具id: [{ key, label }] }，用于分部位材质编辑
const furniturePartsMap = ref({})
function onFurnitureParts(map) { furniturePartsMap.value = map || {} }
const selectedFurnitureParts = computed(() => {
  const fu = selectedFurniture.value
  return fu ? (furniturePartsMap.value[fu.id] || []) : []
})
const hasFurniturePartOverrides = computed(() => {
  const parts = selectedFurniture.value?.parts
  return Boolean(parts && Object.keys(parts).length)
})
function furniturePartTexture(key) {
  const part = selectedFurniture.value?.parts?.[key]
  return (part && part.texture) || 'original'
}
function furniturePartColor(key) {
  const fu = selectedFurniture.value
  const part = fu?.parts?.[key]
  return (part && part.color) || (fu && fu.color) || '#ffffff'
}
// 写入/清理单个部位覆盖：纹理选回「默认设计材质」且无自定义色时删除该部位
function setFurniturePartTexture(key, texture) {
  const fu = selectedFurniture.value
  if (!fu) return
  if (!fu.parts) fu.parts = {}
  const next = { ...(fu.parts[key] || {}) }
  if (!texture || texture === 'original') delete next.texture
  else next.texture = texture
  if (next.texture || next.color) fu.parts[key] = next
  else delete fu.parts[key]
}
function setFurniturePartColor(key, color) {
  const fu = selectedFurniture.value
  if (!fu) return
  if (!fu.parts) fu.parts = {}
  const next = { ...(fu.parts[key] || {}) }
  if (color) next.color = color
  else delete next.color
  if (next.texture || next.color) fu.parts[key] = next
  else delete fu.parts[key]
}
function resetFurniturePart(key) {
  const fu = selectedFurniture.value
  if (fu && fu.parts) delete fu.parts[key]
}
function resetFurnitureParts() {
  const fu = selectedFurniture.value
  if (fu) fu.parts = {}
}

function onFurnitureDragStart({ item, x, y }) {
  furnitureDrag.value = { item, x, y }
  window.addEventListener('pointermove', onFurniturePaletteMove)
  window.addEventListener('pointerup', onFurniturePaletteUp, { once: true })
}
function onFurniturePaletteMove(e) {
  if (furnitureDrag.value) { furnitureDrag.value.x = e.clientX; furnitureDrag.value.y = e.clientY }
}
function onFurniturePaletteUp(e) {
  window.removeEventListener('pointermove', onFurniturePaletteMove)
  const drag = furnitureDrag.value
  furnitureDrag.value = null
  if (!drag) return
  const el = document.elementFromPoint(e.clientX, e.clientY)
  const hitCanvas = el && (el.closest ? el.closest('[data-fp-canvas]') : null)
  if (!hitCanvas || !canvas3d.value) return
  const p = canvas3d.value.clientToPlan(e.clientX, e.clientY)
  if (!p) return
  const grid = doc.canvas.grid || 20
  const x = clamp(snap(p.x, grid), 20, doc.canvas.w - 20)
  const y = clamp(snap(p.y, grid), 20, doc.canvas.h - 20)
  const fu = furnitureFromCatalog(drag.item, x, y)
  clearSelection()
  floor.value.furniture.push(fu)
  selectedFurnitureId.value = fu.id
}
function onFurnitureAdd(item) {
  const grid = doc.canvas.grid || 20
  const x = snap(doc.canvas.w / 2, grid)
  const y = snap(doc.canvas.h / 2, grid)
  const fu = furnitureFromCatalog(item, x, y)
  clearSelection()
  floor.value.furniture.push(fu)
  selectedFurnitureId.value = fu.id
}
function onFurnitureClick(fu) {
  multiKeys.value = []
  selectedFurnitureId.value = fu.id
  selectedWallId.value = ''
  selectedRoomId.value = ''
  selectedId.value = ''
  selectedLightId.value = ''
  selectedFloorId.value = ''
}
function onFurnitureMoved() { /* 位置已写入文档，深监听自动保存 */ }
function rotateFurniture(d) {
  const fu = selectedFurniture.value
  if (!fu) return
  fu.rotation = (((fu.rotation || 0) + d) % 360 + 360) % 360
}
function deleteSelectedFurniture() {
  const i = floor.value.furniture.findIndex((f) => f.id === selectedFurnitureId.value)
  if (i < 0) { selectedFurnitureId.value = ''; return }
  pushHistory()
  floor.value.furniture.splice(i, 1)
  selectedFurnitureId.value = ''
}
function deleteSelectedLight() {
  const i = floor.value.lights.findIndex((light) => light.id === selectedLightId.value)
  if (i < 0) { selectedLightId.value = ''; return }
  pushHistory()
  floor.value.lights.splice(i, 1)
  selectedLightId.value = ''
}
function deleteSelectedWall() {
  const id = selectedWallId.value
  const i = floor.value.walls.findIndex((w) => w.id === id)
  if (i < 0) { selectedWallId.value = ''; return }
  pushHistory()
  floor.value.walls.splice(i, 1)
  // 连带删除挂在墙上的门窗洞口
  floor.value.openings = floor.value.openings.filter((o) => o.wallId !== id)
  selectedWallId.value = ''
}
function deleteSelectedRoom() {
  const i = floor.value.rooms.findIndex((r) => r.id === selectedRoomId.value)
  if (i < 0) { selectedRoomId.value = ''; return }
  pushHistory()
  floor.value.rooms.splice(i, 1)
  selectedRoomId.value = ''
}
// 删除自定义地板轮廓
function deleteSelectedFloorShape() {
  if (!floor.value.floorPoly) { selectedFloorId.value = ''; return }
  pushHistory()
  floor.value.floorPoly = null
  selectedFloorId.value = ''
}

// 从已画墙自动生成房间轮廓：提取所有墙段端点，计算凸包作为房间多边形
function fillRoomFromWalls() {
  if (!selectedRoom.value) return
  const walls = floor.value.walls
  if (!walls.length) { toast('当前楼层还没有画墙'); return }
  // 收集所有墙端点
  const pts = []
  for (const w of walls) {
    for (const p of (w.pts || [])) pts.push(p)
  }
  if (pts.length < 3) { toast('墙段端点不足，无法生成轮廓'); return }
  // Andrew 单调链凸包
  const sorted = [...pts].sort((a, b) => a[0] - b[0] || a[1] - b[1])
  const cross = (o, a, b) => (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
  const lower = []
  for (const p of sorted) {
    while (lower.length >= 2 && cross(lower[lower.length - 2], lower[lower.length - 1], p) <= 0) lower.pop()
    lower.push(p)
  }
  const upper = []
  for (let i = sorted.length - 1; i >= 0; i--) {
    const p = sorted[i]
    while (upper.length >= 2 && cross(upper[upper.length - 2], upper[upper.length - 1], p) <= 0) upper.pop()
    upper.push(p)
  }
  lower.pop(); upper.pop()
  const hull = [...lower, ...upper]
  if (hull.length < 3) { toast('无法生成有效轮廓'); return }
  pushHistory()
  selectedRoom.value.poly = hull
  toast(`已从 ${walls.length} 段墙生成房间轮廓（凸包近似）`)
}

// ================= 编辑：选中设备设置 =================
const settingsDev = computed(() => floor.value.devices.find((d) => d.id === selectedId.value) || null)
const settingsEntity = computed(() => (settingsDev.value?.entityId ? entityStates[settingsDev.value.entityId] : null) || null)
const settingsName = computed(() => {
  const dev = settingsDev.value
  if (!dev) return ''
  const reg = dev.deviceId ? regById.value.get(dev.deviceId) : null
  return reg?.display_name || settingsEntity.value?.friendly_name || dev.entityId || '设备'
})
function deleteSelected() {
  const list = floor.value.devices
  const i = list.findIndex((d) => d.id === selectedId.value)
  if (i < 0) { selectedId.value = ''; return }
  pushHistory()
  list.splice(i, 1)
  selectedId.value = ''
}

// ================= 编辑：楼层 / 背景图 =================
function addFloor() {
  pushHistory()
  doc.floors.push(defaultFloor(`${doc.floors.length + 1}层`))
  floorIdx.value = doc.floors.length - 1
}
function delFloor() {
  if (doc.floors.length <= 1) return
  if (!window.confirm(`删除楼层「${floor.value.name}」？`)) return
  pushHistory()
  doc.floors.splice(floorIdx.value, 1)
  floorIdx.value = Math.min(floorIdx.value, doc.floors.length - 1)
}
function onBgUpload(dataUrl) { pushHistory(); floor.value.bg.dataUrl = dataUrl }

// ================= 编辑：统一删除 / 清除选择 / 复制 =================
function deleteCurrentSelection() {
  if (multiKeys.value.length >= 2) { deleteMulti(); return }
  if (selectedId.value) { deleteSelected(); return }
  if (selectedWallId.value) { deleteSelectedWall(); return }
  if (selectedRoomId.value) { deleteSelectedRoom(); return }
  if (selectedFurnitureId.value) { deleteSelectedFurniture(); return }
  if (selectedLightId.value) { deleteSelectedLight(); return }
  if (selectedFloorId.value) deleteSelectedFloorShape()
}
function clearSelection() {
  selectedId.value = ''
  selectedWallId.value = ''
  selectedRoomId.value = ''
  selectedFurnitureId.value = ''
  selectedLightId.value = ''
  selectedFloorId.value = ''
  multiKeys.value = []
}
// 复制当前选中（家具 / 墙），偏移 28px 并选中新对象
function duplicateSelection() {
  if (selectedLight.value) {
    const light = selectedLight.value
    const clone = JSON.parse(JSON.stringify(light))
    clone.id = uid('light')
    clone.x = clamp(light.x + 28, 18, doc.canvas.w - 18)
    clone.y = clamp(light.y + 28, 18, doc.canvas.h - 18)
    pushHistory()
    floor.value.lights.push(clone)
    clearSelection()
    selectedLightId.value = clone.id
    return
  }
  if (selectedFurniture.value) {
    const fu = selectedFurniture.value
    const clone = JSON.parse(JSON.stringify(fu))
    clone.id = uid('fu')
    clone.x = clamp(fu.x + 28, 0, doc.canvas.w)
    clone.y = clamp(fu.y + 28, 0, doc.canvas.h)
    pushHistory()
    floor.value.furniture.push(clone)
    clearSelection()
    selectedFurnitureId.value = clone.id
    return
  }
  if (selectedWall.value) {
    const w = selectedWall.value
    pushHistory()
    const clone = { id: uid('w'), pts: w.pts.map((p) => [clamp(p[0] + 28, 0, doc.canvas.w), clamp(p[1] + 28, 0, doc.canvas.h)]), h: w.h, t: w.t }
    floor.value.walls.push(clone)
    clearSelection()
    selectedWallId.value = clone.id
    return
  }
  toast('选中家具或墙体后可复制')
}

// ================= 框选 / 多选操作 =================
function syncSingleFromKey(k) {
  const [t, id] = k.split(':')
  selectedId.value = ''; selectedFurnitureId.value = ''; selectedLightId.value = ''
  selectedWallId.value = ''; selectedRoomId.value = ''; selectedFloorId.value = ''
  if (t === 'device') selectedId.value = id
  else if (t === 'furniture') selectedFurnitureId.value = id
  else if (t === 'light') selectedLightId.value = id
  else if (t === 'wall') selectedWallId.value = id
  else if (t === 'room') selectedRoomId.value = id
  else if (t === 'floor') selectedFloorId.value = id
}
function onMarqueeSelect({ keys, additive }) {
  if (!keys.length) { if (!additive) multiKeys.value = []; return }
  let next
  if (additive) {
    const set = new Set(multiKeys.value)
    for (const k of keys) set.has(k) ? set.delete(k) : set.add(k)
    next = [...set]
  } else next = keys.slice()
  multiKeys.value = next
  if (next.length === 1) syncSingleFromKey(next[0])
  else { selectedId.value = ''; selectedWallId.value = ''; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedLightId.value = ''; selectedFloorId.value = '' }
}
// 批量删除（含墙的连带洞口）
function deleteMulti() {
  if (!multiKeys.value.length) return
  pushHistory()
  const keys = new Set(multiKeys.value)
  floor.value.devices = floor.value.devices.filter((d) => !keys.has(`device:${d.id}`))
  floor.value.furniture = floor.value.furniture.filter((f) => !keys.has(`furniture:${f.id}`))
  floor.value.lights = floor.value.lights.filter((light) => !keys.has(`light:${light.id}`))
  const deadWalls = new Set()
  floor.value.walls = floor.value.walls.filter((w) => {
    if (keys.has(`wall:${w.id}`)) { deadWalls.add(w.id); return false }
    return true
  })
  floor.value.openings = floor.value.openings.filter((o) => !deadWalls.has(o.wallId))
  floor.value.rooms = floor.value.rooms.filter((r) => !keys.has(`room:${r.id}`))
  if (keys.has(`floor:${floor.value.id}`)) floor.value.floorPoly = null
  multiKeys.value = []
}
// 批量复制（设备/家具/墙），选中所有副本
function duplicateMulti() {
  if (!multiKeys.value.length) return
  pushHistory()
  const keys = new Set(multiKeys.value)
  const nk = []
  const cloneAt = (o, type) => {
    const c = JSON.parse(JSON.stringify(o))
    c.id = uid(type)
    c.x = clamp(o.x + 28, 0, doc.canvas.w)
    c.y = clamp(o.y + 28, 0, doc.canvas.h)
    return c
  }
  for (const d of floor.value.devices.filter((x) => keys.has(`device:${x.id}`))) {
    const c = cloneAt(d, 'd'); floor.value.devices.push(c); nk.push(`device:${c.id}`)
  }
  for (const f of floor.value.furniture.filter((x) => keys.has(`furniture:${x.id}`))) {
    const c = cloneAt(f, 'fu'); floor.value.furniture.push(c); nk.push(`furniture:${c.id}`)
  }
  for (const light of floor.value.lights.filter((x) => keys.has(`light:${x.id}`))) {
    const c = cloneAt(light, 'light')
    c.x = clamp(c.x, 18, doc.canvas.w - 18); c.y = clamp(c.y, 18, doc.canvas.h - 18)
    floor.value.lights.push(c); nk.push(`light:${c.id}`)
  }
  for (const w of floor.value.walls.filter((x) => keys.has(`wall:${x.id}`))) {
    const c = { id: uid('w'), pts: w.pts.map((p) => [clamp(p[0] + 28, 0, doc.canvas.w), clamp(p[1] + 28, 0, doc.canvas.h)]), h: w.h, t: w.t }
    floor.value.walls.push(c); nk.push(`wall:${c.id}`)
  }
  multiKeys.value = nk
  if (nk.length === 1) syncSingleFromKey(nk[0])
}

// ================= 右键上下文菜单 =================
function openContextMenu({ x, y, key }) {
  // 右击对象：若与当前选择不符则切换选择
  if (key && !multiKeys.value.includes(key)) {
    clearSelection()
    syncSingleFromKey(key)
  }
  contextMenu.value = { x, y, key }
}
function closeContextMenu() { contextMenu.value = null }
function ctxDelete() { closeContextMenu(); if (multiKeys.value.length >= 2) deleteMulti(); else deleteCurrentSelection() }
function ctxDuplicate() { closeContextMenu(); if (multiKeys.value.length >= 2) duplicateMulti(); else duplicateSelection() }
function ctxSelectAll() {
  closeContextMenu()
  multiKeys.value = []
  const objs = []
  for (const d of floor.value.devices) objs.push(`device:${d.id}`)
  for (const f of floor.value.furniture) objs.push(`furniture:${f.id}`)
  for (const light of floor.value.lights) objs.push(`light:${light.id}`)
  for (const w of floor.value.walls) objs.push(`wall:${w.id}`)
  for (const r of floor.value.rooms) objs.push(`room:${r.id}`)
  if (floor.value.floorPoly) objs.push(`floor:${floor.value.id}`)
  multiKeys.value = objs
  if (objs.length === 1) syncSingleFromKey(objs[0])
}
function ctxFitView() { closeContextMenu(); canvas3d.value?.zoomToFit?.() }
function ctxUndo() { closeContextMenu(); undo() }
function ctxRedo() { closeContextMenu(); redo() }

// ================= 全局键盘快捷键 =================
function isEditableTarget(t) {
  if (!t || !t.tagName) return false
  return t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable
}
function onGlobalKey(e) {
  if (!editMode.value) return
  const meta = e.ctrlKey || e.metaKey
  const k = e.key
  if (meta && (k === 'z' || k === 'Z')) { e.preventDefault(); if (e.shiftKey) redo(); else undo(); return }
  if (meta && (k === 'y' || k === 'Y')) { e.preventDefault(); redo(); return }
  if (meta && (k === 'd' || k === 'D')) {
    e.preventDefault()
    if (multiKeys.value.length >= 2) duplicateMulti(); else duplicateSelection()
    return
  }
  if (meta && (k === 'a' || k === 'A')) {
    // 输入框内保留原生「全选文本」，仅在画布上全选对象
    if (isEditableTarget(e.target)) return
    e.preventDefault()
    ctxSelectAll()
    return
  }
  if (isEditableTarget(e.target)) return    // 输入框内不触发删除/Escape
  if (k === 'Delete' || k === 'Backspace') { e.preventDefault(); deleteCurrentSelection() }
  else if (k === 'Escape') {
    if (contextMenu.value) { closeContextMenu(); return }
    if (tool.value) return                     // 绘制中由 2D 子组件处理
    if (multiKeys.value.length) { multiKeys.value = []; return }
    clearSelection()
  }
}

// ================= 生命周期 =================
// APK 俯冲入场：HomeMap 触发 startDive('map') 后路由到本页。
// 本页根 div 从 opacity:0 + scale:1.08 立刻 animate 到 opacity:1 + scale:1，
// 与地图端 3.4× 俯冲 → 路由跳转的视觉缝隙完美衔接。
const diveEntryStyle = ref({})
let diveReset = null

// 俯冲入场：户型图以家图标位置为 transform-origin，从 1.18× + 8° 倾角落定到 1× + 0°。
// 不做淡入 —— 画面由「地图绕房子倒下 + 房子胀满」交接过来，淡入会露出背景。
if (isApk && diveActive.value && diveFrom.value === 'map') {
  const fpCfg = DIVE_CONFIG.forward.floorplan
  const camCfg = DIVE_CONFIG.forward.camera
  const entryMs = Math.round(DIVE_CONFIG.forward.durationMs * fpCfg.fadeSpan)
  const origin = `${diveStage.x}px ${diveStage.y}px`
  diveEntryStyle.value = {
    transformOrigin: origin,
    transform: `perspective(${camCfg.perspective}px) rotateX(${fpCfg.tiltFromDeg}deg) scale(${fpCfg.scaleFrom})`,
    transition: 'none',
  }
  nextTick(() => {
    requestAnimationFrame(() => {
      diveEntryStyle.value = {
        transformOrigin: origin,
        transform: `perspective(${camCfg.perspective}px) rotateX(0deg) scale(${fpCfg.scaleTo})`,
        transition: `transform ${entryMs}ms ${EASE_OUT_CUBIC_CSS}`,
      }
    })
  })
}

// 反向握手：路由守卫置位 diveExit 后，户型图先淡出、俯冲舞台同步变暗，
// 等待结束后守卫才放行导航 —— 换页瞬间不会露出空背景（原型外新增的补偿段）。
const exitCfg = DIVE_CONFIG.backward
watch(diveExit, (on) => {
  if (!on) return
  const ms = exitCfg.exitMs
  // 舞台用整块暗场（hole=0）接住画面，反向第一帧从同一暗场淡出，不出现空背景
  setDiveStage({ opacity: 0, transitionMs: ms })
  nextTick(() => {
    requestAnimationFrame(() => setDiveStage({ opacity: 1, transitionMs: ms }))
  })
  diveEntryStyle.value = {
    opacity: 0,
    transform: `scale(${exitCfg.floorplan.scaleTo})`,
    transition: `opacity ${ms}ms ease-in, transform ${ms}ms ease-in`,
  }
})

let stopWatch = null
onMounted(async () => {
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onGlobalKey)
  await loadDoc()
  if (store.ready && store.activeID > 0) loadRegistry()
  // 实例切换 → 注册表变化，重新拉取（文档为用户级，不随实例变）
  stopWatch = watch(() => store.activeID, (id) => { if (id > 0) loadRegistry(true) })
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onGlobalKey)
  window.removeEventListener('pointermove', onPaletteMove)
  window.removeEventListener('pointermove', onFurniturePaletteMove)
  if (saveTimer) clearTimeout(saveTimer)
  if (stopWatch) stopWatch()
})
</script>
