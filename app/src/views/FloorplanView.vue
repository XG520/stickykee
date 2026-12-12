<!-- 户型图页：可编辑平面图 + 2D/3D 切换 + 米家风格设备控制。
     文档存 user_prefs 的 floorplan_doc key（JSON），编辑后 800ms 防抖保存。
     查看态：点击设备图标弹控制窗（复用 EntityMoreInfo）、房间高亮浮层、移动端底部胶囊条。
     编辑态（仅桌面）：拖放设备、画墙/画房间、背景图上传、设备图标自定义。 -->
<template>
  <div
    ref="pageRoot"
    :class="bleedClass"
    :style="[diveEntryStyle, viewBleedStyle]"
    style="will-change:opacity,transform"
  >
    <!-- 页面标题只保留给屏读器 -->
    <h1 class="sr-only">户型图</h1>
  <!-- 高度必须是确定值：移动端也要给 h-*（仅 min-h 会让 h-full 百分比链失效，
       画布 holder 塌陷为 0 高 → 缩放控件锚到顶部压住工具条、画布不可见）
       查看态：整页铺满（左右出血、去掉页面内边距），3D 背景延伸到浏览器边缘 -->
  <div class="flex flex-col overflow-hidden"
    :class="editMode
      ? 'border border-border rounded-2xl bg-background/30 h-[calc(100dvh-12rem)] min-h-[24rem] lg:h-[calc(100vh-13rem)] lg:min-h-[26rem]'
      : 'border-0 rounded-none bg-transparent h-full'"
    :style="apkLandscape && editMode ? { height: 'calc(100dvh - 4.5rem)', minHeight: '14rem' } : null">
    <!-- 工具栏：仅 Web 桌面显示（APK 与窄屏既不能编辑，展示态也不需要保存按钮） -->
    <FloorplanToolbar
      v-if="canEdit"
      :edit-mode="editMode" :can-edit="canEdit" @toggle-edit="toggleEdit"
      :tool="tool" @update:tool="setTool"
      :save-state="saveState" :floor-count="doc.floors.length"
      :can-undo="canUndo" :can-redo="canRedo"
      :has-selection="multiKeys.length > 0 || Boolean(selectedFurnitureId)"
      @add-floor="addFloor" @del-floor="delFloor" @bg-upload="onBgUpload" @save="saveNow"
      @undo="undo" @redo="redo"
      @export-doc="exportDocJson" @import-doc="importDocFile" @export-selection="exportSelectionJson"
    />

    <!-- 楼层切换、绘制参数与选中项属性：楼层条叠在画布左上，其余收进右侧检查器 -->
    <div class="relative flex flex-1 min-h-0 flex-col lg:flex-row">
      <!-- 画布区：3D 场景铺满剩余空间，楼层/选中项/图例以浮层叠在场景上 -->
      <section class="relative flex-1 min-w-0 flex flex-col min-h-0">
        <div class="relative flex-1 min-h-0" @mouseenter="hintVisible = true" @mouseleave="hintVisible = false">
          <!-- 3D 画布：既用于展示也用于编辑（墙/房间/门窗/家具/设备均在 3D 中操作） -->
          <FloorplanCanvas3D
            v-if="loaded"
            ref="canvas3d"
            :canvas="doc.canvas" :floor="floor" :items="items"
            :light-states="lightStates"
            :edit-mode="editMode" :tool="tool"
            :selected-furniture-id="selectedFurnitureId"
            :selected-wall-id="selectedWallId" :selected-room-id="selectedRoomId" :selected-floor-id="selectedFloorId"
            :selected-light-id="selectedLightId" :selected-device-id="selectedId"
            :selected-opening-id="selectedOpeningId"
            :snaps="snaps"
            :multi-keys="multiKeys"
            @device-click="onDeviceClick" @device-moved="onDeviceMoved"
            @room-click="onRoomClick" @blank-click="onBlankClick"
            @wall-done="onWallDone" @room-done="onRoomDone" @floor-done="onFloorDone" @opening-place="onOpeningPlace"
            @opening-click="onOpeningClick" @opening-moved="onOpeningMoved"
            @furniture-click="onFurnitureClick" @furniture-moved="onFurnitureMoved"
            @wall-click="onWallClick" @wall-moved="onWallMoved" @room-moved="onRoomMoved"
            @edit-begin="pushHistory"
            @floor-click="onFloorClick" @floor-moved="onFloorMoved"
            @light-place="onLightPlace" @light-click="onLightClick" @light-moved="onLightMoved"
            @marquee-select="onMarqueeSelect" @context-menu="openContextMenu"
            @furniture-parts="onFurnitureParts"
            @draft-change="onDraftChange"
            @toggle-lock="toggleLock"
          />
          <!-- 加载占位：文档从后端拉取完成前不挂载 3D 画布，避免默认空地板闪现 -->
          <div v-else class="absolute inset-0 z-10 flex items-center justify-center bg-surface/40">
            <div class="flex items-center gap-2 text-sm text-muted">
              <span class="material-symbols-outlined text-lg animate-spin" aria-hidden="true">sync</span>
              <span>正在加载户型图…</span>
            </div>
          </div>

          <!-- 左上浮层：楼层切换 + 当前选中对象（点一下跳到右侧属性页） -->
          <div v-if="!embedMode" class="absolute top-2 z-10 flex items-center gap-1.5 max-w-[calc(100%-9.5rem)]"
            :class="editMode ? 'left-[4.75rem]' : 'left-2'">
            <div class="flex items-center gap-0.5 px-1 py-1" :class="editMode ? 'rounded-full border border-border bg-surface/85 backdrop-blur shadow-md' : ''">
              <span class="material-symbols-outlined text-sm text-muted ml-1.5" aria-hidden="true">layers</span>
              <button
                v-for="(f, i) in doc.floors" :key="f.id"
                class="px-2.5 py-1 rounded-full text-[11px] font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="floorIdx === i ? 'bg-primary/15 text-primary' : 'text-muted hover:text-on-surface'"
                :aria-pressed="floorIdx === i" :title="'切换到 ' + f.name" @click="floorIdx = i"
              >{{ f.name }}</button>
            </div>
            <button
              v-if="editMode && selectionLabel"
              type="button"
              class="flex items-center gap-1.5 min-w-0 rounded-full border border-primary/40 bg-primary/10 backdrop-blur px-3 py-1.5 text-[11px] font-body font-medium text-primary shadow-md hover:border-primary/60 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              title="在右侧属性面板中编辑" @click="dockTab = 'props'; dockCollapsed = false"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ selectionIcon }}</span>
              <span class="truncate max-w-28">{{ selectionLabel }}</span>
            </button>
          </div>

          <!-- 绘制参数与实时尺寸：墙/房间/地板工具激活时叠在楼层条下方 -->
          <div
            v-if="editMode && (tool === 'wall' || tool === 'room' || tool === 'floor' || tool === 'door' || tool === 'window')"
            class="absolute top-[4.75rem] left-2 z-10 flex flex-wrap items-center gap-x-3 gap-y-1.5 rounded-xl border border-border bg-surface/90 backdrop-blur px-3 py-1.5 shadow-md max-w-[calc(100%-1rem)]"
          >
            <template v-if="tool === 'wall'">
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">height</span>
                <span>墙高</span>
                <input v-model.number="wallH" type="range" min="1.5" max="5" step="0.05" class="w-16 accent-primary cursor-pointer" :aria-label="'墙高 ' + wallH.toFixed(2) + ' 米'" />
                <span class="w-10 tabular-nums">{{ wallH.toFixed(2) }}m</span>
              </label>
              <span class="w-px h-4 bg-border/70" aria-hidden="true"></span>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">width_normal</span>
                <span>墙厚</span>
                <input v-model.number="wallT" type="range" min="0.04" max="0.4" step="0.01" class="w-16 accent-primary cursor-pointer" :aria-label="'墙厚 ' + (wallT * 100).toFixed(0) + ' 厘米'" />
                <span class="w-10 tabular-nums">{{ (wallT * 100).toFixed(0) }}cm</span>
              </label>
              <span class="w-px h-4 bg-border/70" aria-hidden="true"></span>
            </template>
            <!-- 门窗样式：放置前先选样式，落洞口时带默认宽高 -->
            <template v-if="tool === 'door' || tool === 'window'">
              <span class="flex items-center gap-1 text-[11px] font-body text-muted">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ tool === 'door' ? 'door_front' : 'window' }}</span>
                {{ tool === 'door' ? '门样式' : '窗样式' }}
              </span>
              <button
                v-for="s in OPENING_STYLES[tool]" :key="s.style" type="button"
                class="flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="openingStyle[tool] === s.style ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                :aria-pressed="openingStyle[tool] === s.style"
                :title="s.name + '（默认 ' + s.width + '×' + s.height + 'cm）'"
                @click="openingStyle[tool] = s.style"
              >{{ s.name }}</button>
              <span class="text-[10px] text-faint">单击墙面放置</span>
            </template>
            <!-- 实时尺寸：本段落点长度/角度 + 吸附类型；也可直接输入长度回车落点 -->
            <template v-if="draftInfo.active">
              <span class="flex items-center gap-1 text-[11px] font-body text-info tabular-nums">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">straighten</span>
                本段 {{ (draftInfo.segLen / 100).toFixed(2) }} m · {{ draftInfo.angle }}°
                <span v-if="draftInfo.snap" class="ml-1 rounded-md border border-primary/50 bg-primary/10 px-1.5 py-0.5 text-[10px] text-primary">{{ draftInfo.snap }}吸附</span>
                <span class="ml-1 text-muted">合计 {{ (draftInfo.total / 100).toFixed(2) }} m</span>
              </span>
              <label class="flex items-center gap-1 text-[11px] font-body text-muted">
                <span>长度</span>
                <input
                  v-model.number="draftLen" type="number" min="0.1" max="50" step="0.1"
                  class="w-16 px-2 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="输入本段长度（米），回车落点" @keydown.enter.prevent="commitDraftLen"
                />
                <span>m</span>
                <span>方向</span>
                <input
                  v-model="draftAngle" type="number" min="0" max="359" step="1" placeholder="鼠标"
                  class="w-14 px-2 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="输入方向角度，0 度向右，顺时针；留空跟随鼠标" @keydown.enter.prevent="commitDraftLen"
                />
                <span>°</span>
                <button type="button" class="flex items-center gap-0.5 rounded-md border border-primary/40 bg-primary/10 px-1.5 py-0.5 text-[10px] font-body text-primary hover:bg-primary/20 transition-colors" title="按输入角度和长度落点；角度留空则沿鼠标方向" @click="commitDraftLen">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">keyboard_return</span>落点
                </button>
                <!-- 多段草稿操作：回退上一点 / 完成 / 取消 -->
                <button type="button" class="flex items-center gap-0.5 rounded-md border border-border bg-surface-alt px-1.5 py-0.5 text-[10px] font-body text-muted hover:text-on-surface hover:border-primary/50 transition-colors" title="删除上一段（Backspace）" @click="undoDraftPoint">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">undo</span>回退
                </button>
                <button type="button" class="flex items-center gap-0.5 rounded-md border border-primary bg-primary px-1.5 py-0.5 text-[10px] font-body text-on-primary hover:bg-primary/90 transition-colors" title="完成本段绘制（回车）" @click="finishDraft">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">check</span>完成
                </button>
                <button type="button" class="flex items-center gap-0.5 rounded-md border border-border bg-surface-alt px-1.5 py-0.5 text-[10px] font-body text-muted hover:text-error hover:border-error/50 transition-colors" title="取消本次绘制（Esc）" @click="cancelDraft">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">close</span>取消
                </button>
              </label>
            </template>
            <span v-else-if="tool !== 'door' && tool !== 'window'" class="text-[11px] font-body text-muted">单击起点 · 移动鼠标定方向，或输入角度与长度 · 回车结束</span>
          </div>

          <!-- 浏览态房间快捷控制入口：保持轻量透明，不遮挡模型 -->
          <button
            v-if="selectedRoom && !editMode && !embedMode"
            class="absolute bottom-3 left-3 rounded-lg px-3 py-2 flex items-center gap-2 text-left text-on-surface/80 hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
            @click="openRoomDevices"
          >
            <span class="material-symbols-outlined text-primary" aria-hidden="true">meeting_room</span>
            <span>
              <span class="block text-on-surface text-sm font-headline font-semibold leading-tight">{{ selectedRoom.name }}</span>
              <span class="block text-muted text-[11px] font-body">{{ roomDetail }}</span>
            </span>
          </button>

          <!-- 编辑工具提示（悬浮式）：pointer-events-none 不拦截画布交互；
               光标悬停/停留在画布时淡入，移出画布淡出 -->
          <div
            v-if="editMode"
            class="absolute bottom-3 left-1/2 -translate-x-1/2 z-20 pointer-events-none flex items-center gap-1 rounded-full border border-border bg-background/90 backdrop-blur-sm px-3 py-1.5 shadow-lg transition-opacity duration-300"
            :class="hintVisible ? 'opacity-100' : 'opacity-0'"
            aria-live="polite"
          >
            <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">info</span>
            <span class="text-[11px] font-body text-info whitespace-nowrap">{{ toolHint }}</span>
          </div>

          <!-- 吸附开关（编辑态右下浮层）：端点 / 角度 -->
          <div
            v-if="editMode"
            class="absolute bottom-3 right-3 z-10 flex items-center gap-0.5 rounded-full border border-border bg-surface/85 backdrop-blur px-1 py-1 shadow-md"
            role="group" aria-label="吸附开关"
          >
            <button
              v-for="s in SNAP_TOGGLES" :key="s.key" type="button"
              class="flex items-center gap-1 rounded-full px-2 py-1 text-[10px] font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              :class="snaps[s.key] ? 'bg-primary/15 text-primary' : 'text-muted hover:text-on-surface'"
              :aria-pressed="snaps[s.key]" :title="s.title" @click="snaps[s.key] = !snaps[s.key]"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ s.icon }}</span>{{ s.name }}
            </button>
            <span class="w-px h-4 bg-border/70 mx-0.5" aria-hidden="true"></span>
            <button
              type="button"
              class="flex items-center justify-center w-6 h-6 rounded-full text-muted hover:bg-primary/10 hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              title="模型居中：把整层模型平移到画布正中" aria-label="模型居中" @click="centerModel"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">center_focus_strong</span>
            </button>
            <span class="w-px h-4 bg-border/70 mx-0.5" aria-hidden="true"></span>
            <button
              type="button"
              class="flex items-center justify-center w-6 h-6 rounded-full text-muted hover:bg-primary/10 hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              title="逆时针旋转模型 90°" aria-label="逆时针旋转模型 90 度" @click="rotateModel(-90)"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_90_degrees_ccw</span>
            </button>
            <button
              type="button"
              class="flex items-center justify-center w-6 h-6 rounded-full text-muted hover:bg-primary/10 hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              title="顺时针旋转模型 90°" aria-label="顺时针旋转模型 90 度" @click="rotateModel(90)"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_90_degrees_cw</span>
            </button>
          </div>

        </div>

        <!-- 移动端：底部横向滚动设备胶囊条（按房间分组）；查看态浮在场景上，保持背景整页铺满 -->
        <div
          v-if="mobileGroups.length && !embedMode"
          class="lg:hidden px-3 py-2 flex gap-4 overflow-x-auto overscroll-x-contain"
          :class="editMode ? 'border-t border-border shrink-0' : 'absolute bottom-0 left-0 right-0 z-10 border-t border-border/60 bg-background/70 backdrop-blur-md'"
          role="list" aria-label="当前楼层设备"
        >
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
      </section>

      <!-- 编辑检查器：添加 / 属性 / 渲染（右侧 dock，可收起把画布放到最大） -->
      <aside v-if="editMode && !dockCollapsed" class="hidden lg:flex w-[21rem] xl:w-[22.5rem] shrink-0 flex-col min-h-0 border-l border-border bg-surface/30">
        <div class="flex items-center gap-1 border-b border-border px-2 py-2">
          <div class="flex flex-1 gap-0.5 rounded-lg bg-surface-alt p-0.5" role="tablist" aria-label="编辑面板">
            <button
              v-for="t in DOCK_TABS" :key="t.key" type="button"
              class="flex-1 flex items-center justify-center gap-1 rounded-md py-1.5 text-[11px] font-body font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
              :class="dockTab === t.key ? 'bg-background text-primary shadow-sm' : 'text-muted hover:text-on-surface'"
              role="tab" :aria-selected="dockTab === t.key" @click="dockTab = t.key"
            >
              <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ t.icon }}</span>{{ t.name }}
            </button>
          </div>
          <button
            type="button"
            class="flex items-center justify-center w-7 h-7 rounded-md text-muted hover:text-on-surface hover:bg-surface-alt transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
            title="收起面板（放大画布）" aria-label="收起面板" @click="dockCollapsed = true"
          >
            <span class="material-symbols-outlined text-base" aria-hidden="true">right_panel_close</span>
          </button>
        </div>

        <!-- 添加：设备 / 家具 -->
        <div v-if="dockTab === 'add'" class="flex flex-1 min-h-0 flex-col p-3">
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
          <DevicePalette v-if="paletteTab === 'device'" class="flex-1 min-h-0" @drag-start="onPaletteDragStart" @add="onPaletteAdd" />
          <FurniturePalette v-else class="flex-1 min-h-0" @drag-start="onFurnitureDragStart" @add="onFurnitureAdd" />
        </div>

        <!-- 对象管理器：按类型列出当前楼层全部对象（单击选中 / 双击聚焦 / 行尾删除） -->
        <div v-else-if="dockTab === 'tree'" class="flex-1 min-h-0 overflow-y-auto overscroll-contain p-2">
          <p v-if="!treeGroups.length" class="rounded-xl border border-dashed border-border bg-surface-alt/30 px-3 py-5 text-center text-[11px] leading-relaxed font-body text-muted">
            当前楼层还没有对象，先从「添加」页放入家具或设备
          </p>
          <section v-for="g in treeGroups" :key="g.key" class="mb-1.5">
            <header class="flex items-center gap-1.5 px-1.5 py-1">
              <span class="material-symbols-outlined text-sm text-muted" aria-hidden="true">{{ g.icon }}</span>
              <h2 class="min-w-0 flex-1 truncate text-[11px] font-body font-semibold text-on-surface">{{ g.label }}</h2>
              <span class="shrink-0 rounded-full bg-surface-alt px-1.5 py-0.5 text-[10px] font-body tabular-nums text-muted">{{ g.rows.length }}</span>
            </header>
            <div
              v-for="row in g.rows" :key="row.key"
              class="group flex items-center gap-0.5 rounded-lg pr-1 transition-colors"
              :class="selectedKey === row.key ? 'bg-primary/12' : 'hover:bg-surface-alt'"
            >
              <button
                type="button"
                class="flex min-w-0 flex-1 items-center gap-1.5 py-1.5 pl-2 text-left rounded-lg transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :class="selectedKey === row.key ? 'text-primary' : 'text-muted hover:text-on-surface'"
                :aria-pressed="selectedKey === row.key"
                title="单击选中 · 双击聚焦" @click="selectTreeRow(row.key)" @dblclick="focusTreeRow(row.key)"
              >
                <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ row.icon }}</span>
                <span class="min-w-0 flex-1 truncate text-[11px] font-body">{{ row.name }}</span>
                <span class="shrink-0 text-[10px] tabular-nums text-faint">{{ row.meta }}</span>
              </button>
              <button
                type="button"
                class="flex shrink-0 items-center justify-center w-6 h-6 rounded-md text-faint opacity-0 transition-opacity hover:text-error group-hover:opacity-100 focus-visible:opacity-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                :aria-label="'删除 ' + row.name" title="删除" @click="deleteTreeRow(row.key)"
              >
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </div>
          </section>
        </div>

        <!-- 属性：选中项 + 场景 / 画布 -->
        <div v-else-if="dockTab === 'props'" class="flex-1 min-h-0 overflow-y-auto overscroll-contain p-3 space-y-3" @focusin.capture="pushHistory">
          <p v-if="!selectionLabel" class="rounded-xl border border-dashed border-border bg-surface-alt/30 px-3 py-5 text-center text-[11px] leading-relaxed font-body text-muted">
            单击画布中的家具 / 墙体 / 房间 / 灯光，即可在此精调尺寸、材质与动作
          </p>

          <!-- 选中家具 -->
          <section v-if="selectedFurniture" class="rounded-xl border border-border/80 bg-surface-alt/40 p-3">
            <header class="flex items-center gap-1.5 mb-2.5">
              <span class="material-symbols-outlined text-sm text-primary" aria-hidden="true">{{ selectedFurniture.icon || 'chair' }}</span>
              <h2 class="min-w-0 flex-1 truncate text-xs font-body font-semibold text-on-surface">家具 · {{ selectedFurniture.name }}</h2>
              <button type="button" class="flex items-center justify-center w-6 h-6 rounded-md text-muted hover:text-error transition-colors" title="删除家具" aria-label="删除家具" @click="deleteSelectedFurniture">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </header>

            <div class="space-y-1.5">
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">位置</span>
                <label class="flex items-center gap-1">
                  <span class="text-[10px] text-faint">X</span>
                  <input v-model.number="selectedFurniture.x" type="number" min="0" :max="doc.canvas.w" step="1"
                    class="w-14 px-1.5 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                    aria-label="家具 X 坐标（厘米）" />
                </label>
                <label class="flex items-center gap-1">
                  <span class="text-[10px] text-faint">Y</span>
                  <input v-model.number="selectedFurniture.y" type="number" min="0" :max="doc.canvas.h" step="1"
                    class="w-14 px-1.5 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                    aria-label="家具 Y 坐标（厘米）" />
                </label>
                <span class="ml-auto text-[10px] text-faint">cm</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">旋转</span>
                <button type="button" class="flex items-center justify-center w-6 h-6 shrink-0 rounded-md border border-border bg-surface-alt text-muted hover:text-primary transition-colors" title="逆时针旋转 45°" aria-label="逆时针旋转 45°" @click="rotateFurniture(-45)">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_left</span>
                </button>
                <button type="button" class="flex items-center justify-center w-6 h-6 shrink-0 rounded-md border border-border bg-surface-alt text-muted hover:text-primary transition-colors" title="顺时针旋转 45°" aria-label="顺时针旋转 45°" @click="rotateFurniture(45)">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_right</span>
                </button>
                <input v-model.number="selectedFurniture.rotation" type="range" min="0" max="359" step="1" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'旋转角度 ' + Math.round(selectedFurniture.rotation || 0) + ' 度'" />
                <span class="w-9 shrink-0 text-right tabular-nums">{{ Math.round(selectedFurniture.rotation || 0) }}°</span>
              </div>
              <!-- 壁挂电视：寸值输入（按 16:9 对角线自动换算宽高） -->
              <label v-if="selectedFurniture.catalogId === 'wall_tv'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">寸值</span>
                <input :value="tvInch" type="number" min="24" max="100" step="1" class="w-14 px-2 py-0.5 rounded-lg border border-border bg-surface-alt text-on-surface tabular-nums" aria-label="电视寸值（英寸）" @change="onTvInchChange" />
                <span class="text-[10px] text-faint">英寸（16:9）</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">宽</span>
                <input v-model.number="selectedFurniture.w" type="range" :disabled="selectedFurniture.catalogId === 'wall_tv'" min="20" max="300" step="5" class="flex-1 min-w-0 accent-primary cursor-pointer" :class="selectedFurniture.catalogId === 'wall_tv' ? 'opacity-40' : ''" :aria-label="'家具宽度 ' + selectedFurniture.w" />
                <span class="w-9 shrink-0 text-right tabular-nums">{{ selectedFurniture.w }}</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">深</span>
                <input v-model.number="selectedFurniture.d" type="range" :disabled="selectedFurniture.catalogId === 'wall_tv'" min="20" max="300" step="5" class="flex-1 min-w-0 accent-primary cursor-pointer" :class="selectedFurniture.catalogId === 'wall_tv' ? 'opacity-40' : ''" :aria-label="'家具深度 ' + selectedFurniture.d" />
                <span class="w-9 shrink-0 text-right tabular-nums">{{ selectedFurniture.d }}</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">离地</span>
                <input v-model.number="selectedFurniture.elev" type="range" min="0" max="300" step="1" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'离地高度 ' + (selectedFurniture.elev || 0) + ' 厘米'" />
                <span class="w-11 shrink-0 text-right tabular-nums">{{ selectedFurniture.elev || 0 }}cm</span>
              </label>
              <div class="flex items-center gap-1 pl-[3.25rem]">
                <button v-for="p in ELEV_PRESETS" :key="p.value" type="button"
                  class="px-1.5 py-0.5 rounded-md border text-[10px] font-body transition-colors"
                  :class="(selectedFurniture.elev || 0) === p.value ? 'border-primary/50 bg-primary/10 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  @click="selectedFurniture.elev = p.value">{{ p.label }}</button>
              </div>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">透明度</span>
                <input v-model.number="selectedFurniture.opacity" type="range" min="0.1" max="1" step="0.05" class="flex-1 min-w-0 accent-primary cursor-pointer" aria-label="家具透明度" />
                <span class="w-11 shrink-0 text-right tabular-nums">{{ Math.round((selectedFurniture.opacity ?? 1) * 100) }}%</span>
              </label>
            </div>

            <div class="mt-3 pt-3 border-t border-border/60 space-y-1.5">
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">颜色</span>
                <input v-model="selectedFurniture.color" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="家具颜色" />
                <span class="ml-auto text-[10px] tabular-nums text-faint">{{ selectedFurniture.w }}×{{ selectedFurniture.d }} cm</span>
              </div>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">材质</span>
                <UiSelect v-model="selectedFurniture.texture" :options="furnitureTextureOptions" class="flex-1 min-w-0" aria-label="纹理预设" />
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">金属度</span>
                <input v-model.number="selectedFurniture.metalness" type="range" min="0" max="1" step="0.01" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'金属度 ' + selectedFurniture.metalness" />
                <span class="w-8 shrink-0 text-right tabular-nums">{{ selectedFurniture.metalness.toFixed(2) }}</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">粗糙度</span>
                <input v-model.number="selectedFurniture.roughness" type="range" min="0" max="1" step="0.01" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'粗糙度 ' + selectedFurniture.roughness" />
                <span class="w-8 shrink-0 text-right tabular-nums">{{ selectedFurniture.roughness.toFixed(2) }}</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">动作</span>
                <UiSelect v-model="selectedFurniture.animation" :options="animationOptions" class="flex-1 min-w-0" aria-label="模型动作预设" />
              </label>
              <p class="text-[10px] leading-relaxed text-muted">动作随户型保存；点画布右上角播放按钮预览。</p>
            </div>

            <!-- 分部位材质：3D 预览回传可用部位，逐部位覆盖纹理与颜色 -->
            <div v-if="selectedFurnitureParts.length" class="mt-3 pt-3 border-t border-border/60">
              <div class="flex items-center justify-between">
                <p class="text-[11px] font-body font-medium text-on-surface">分部位材质</p>
                <button v-if="hasFurniturePartOverrides" type="button" class="text-[10px] font-body text-muted hover:text-on-surface transition-colors" @click="resetFurnitureParts">全部复位</button>
              </div>
              <div v-for="p in selectedFurnitureParts" :key="p.key" class="flex items-center gap-1.5 mt-1.5">
                <span class="w-14 shrink-0 truncate text-[11px] font-body text-muted" :title="p.label">{{ p.label }}</span>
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

            <!-- 外部模型路径（高级） -->
            <details v-if="selectedFurniture.model" class="mt-3 border-t border-border/60 pt-2">
              <summary class="cursor-pointer select-none text-[11px] font-body text-muted">外部模型与导入</summary>
              <div class="mt-2 flex items-center gap-1.5">
                <button type="button" @click="pickModelFile"
                  class="inline-flex items-center gap-1 h-7 px-2 rounded-lg bg-primary/10 text-primary text-[11px] font-body font-medium hover:bg-primary/20 transition-colors">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">upload_file</span>导入模型文件
                </button>
                <span class="text-[10px] text-faint">.glb / .gltf / .obj</span>
              </div>
              <input ref="modelFileEl" type="file" accept=".glb,.gltf,.obj" class="hidden" @change="importModelFile">
              <div class="mt-2 space-y-1.5">
                <div v-if="isDataUrl(selectedFurniture.model.gltf)" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="material-symbols-outlined text-sm text-success" aria-hidden="true">check_circle</span>
                  <span class="flex-1">已内嵌 glTF 模型</span>
                  <button type="button" class="text-primary hover:underline" @click="clearModelField('gltf')">清除</button>
                </div>
                <label v-else-if="selectedFurniture.model.gltf !== undefined" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">glTF</span>
                  <input v-model="selectedFurniture.model.gltf" type="text" class="flex-1 min-w-0 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/custom/model.gltf" aria-label="glTF 模型路径" />
                </label>
                <div v-if="isDataUrl(selectedFurniture.model.obj)" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="material-symbols-outlined text-sm text-success" aria-hidden="true">check_circle</span>
                  <span class="flex-1">已内嵌 OBJ 模型</span>
                  <button type="button" class="text-primary hover:underline" @click="clearModelField('obj')">清除</button>
                </div>
                <label v-else-if="selectedFurniture.model.obj !== undefined && selectedFurniture.model.gltf === undefined" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">OBJ</span>
                  <input v-model="selectedFurniture.model.obj" type="text" class="flex-1 min-w-0 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/custom/model.obj" aria-label="OBJ 模型路径" />
                </label>
                <label v-if="selectedFurniture.model.mtl" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">MTL</span>
                  <input v-model="selectedFurniture.model.mtl" type="text" class="flex-1 min-w-0 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" placeholder="models/furniture/…/x.mtl" aria-label="MTL 材质路径" />
                </label>
              </div>
            </details>
          </section>

          <!-- 选中墙体 -->
          <section v-if="selectedWall" class="rounded-xl border border-border/80 bg-surface-alt/40 p-3">
            <header class="flex items-center gap-1.5 mb-2.5">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">square_foot</span>
              <h2 class="min-w-0 flex-1 truncate text-xs font-body font-semibold text-on-surface">墙体</h2>
              <button type="button" class="flex items-center justify-center w-6 h-6 rounded-md text-muted hover:text-error transition-colors" title="删除墙体" aria-label="删除墙体" @click="deleteSelectedWall">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </header>
            <div class="space-y-1.5">
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">墙高</span>
                <input v-model.number="selectedWall.h" type="range" min="1.5" max="5" step="0.05" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'墙高 ' + (selectedWall.h || 2.8).toFixed(2) + ' 米'" />
                <span class="w-11 shrink-0 text-right tabular-nums">{{ (selectedWall.h || 2.8).toFixed(2) }}m</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">墙厚</span>
                <input v-model.number="selectedWall.t" type="range" min="0.04" max="0.4" step="0.01" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'墙厚 ' + ((selectedWall.t || 0.12) * 100).toFixed(0) + ' 厘米'" />
                <span class="w-11 shrink-0 text-right tabular-nums">{{ ((selectedWall.t || 0.12) * 100).toFixed(0) }}cm</span>
              </label>
              <!-- 尺寸输入：末段长度/角度（两点墙即整面墙），改动只移动末端点 -->
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted pt-1">
                <span class="w-11 shrink-0">段长</span>
                <input :value="(wallSeg.lenCm / 100).toFixed(2)" type="number" min="0.1" max="50" step="0.01"
                  class="w-20 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="末段长度（米）" @change="setWallSegLen(Number($event.target.value) * 100)" />
                <span class="text-[10px] text-faint">m</span>
                <span class="ml-auto text-[10px] text-faint tabular-nums">总长 {{ (wallTotal / 100).toFixed(2) }} m</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">末段角</span>
                <input :value="wallSeg.angle" type="number" min="0" max="359" step="1"
                  class="w-20 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="末段角度（度，0 度向右，顺时针）" @change="setWallSegAngle($event.target.value)" />
                <span class="text-[10px] text-faint">°</span>
                <span class="ml-auto text-[10px] text-faint">{{ (selectedWall.pts || []).length - 1 }} 段</span>
              </div>
              <!-- 多段墙拆分：L 形/折线墙拆成独立直墙，可单独选中/删除其中一段 -->
              <button
                v-if="(selectedWall.pts || []).length >= 3"
                type="button"
                class="w-full mt-1.5 flex items-center justify-center gap-1 rounded-lg border border-primary/40 bg-primary/10 px-2 py-1.5 text-[11px] font-body text-primary hover:bg-primary/20 transition-colors"
                title="把这根多段墙拆成独立直墙，之后可单独删除/选中其中一段"
                @click="splitSelectedWall"
              >
                <span class="material-symbols-outlined text-sm" aria-hidden="true">call_split</span>
                拆分为 {{ (selectedWall.pts || []).length - 1 }} 段独立墙
              </button>
            </div>
          </section>

          <!-- 选中门窗：样式 / 开闭方向 / 材质 / 尺寸，可直接拖动洞口移动 -->
          <section v-if="selectedOpening" class="rounded-xl border border-border/80 bg-surface-alt/40 p-3">
            <header class="flex items-center gap-1.5 mb-2.5">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">{{ selectedOpening.kind === 'door' ? 'door_front' : 'window' }}</span>
              <h2 class="min-w-0 flex-1 truncate text-xs font-body font-semibold text-on-surface">门窗 · {{ selectedOpening.kind === 'door' ? '门' : '窗' }}</h2>
              <button type="button" class="flex items-center justify-center w-6 h-6 rounded-md text-muted hover:text-error transition-colors" title="删除门窗" aria-label="删除门窗" @click="deleteSelectedOpening">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </header>
            <div class="space-y-1.5">
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">类型</span>
                <button
                  v-for="k in OPENING_KINDS" :key="k.value" type="button"
                  class="flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                  :class="selectedOpening.kind === k.value ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  :aria-pressed="selectedOpening.kind === k.value" @click="setOpeningKind(k.value)"
                >
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">{{ k.icon }}</span>{{ k.name }}
                </button>
              </div>
              <div class="flex flex-wrap items-center gap-1 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">样式</span>
                <button
                  v-for="s in OPENING_STYLES[selectedOpening.kind]" :key="s.style" type="button"
                  class="flex items-center gap-1 rounded-lg border px-2 py-1 text-[11px] font-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                  :class="selectedOpening.style === s.style ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  :aria-pressed="selectedOpening.style === s.style"
                  :title="s.name + '（默认 ' + s.width + '×' + s.height + 'cm）'"
                  @click="setOpeningStyle(s.style)"
                >{{ s.name }}</button>
              </div>
              <div v-if="selectedOpeningMotion !== 'fixed'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">开度</span>
                <input v-model.number="selectedOpening.open" type="range" min="0" max="1" step="0.01"
                  class="flex-1 min-w-0 accent-primary cursor-pointer"
                  :aria-label="'门窗开度 ' + Math.round((selectedOpening.open || 0) * 100) + '%'"
                  @change="normalizeOpening" />
                <span class="w-11 shrink-0 text-right tabular-nums text-on-surface">{{ selectedOpeningState }}</span>
              </div>
              <div v-else class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">状态</span>
                <span class="text-[10px] text-faint">固定样式，不可开合</span>
              </div>
              <div v-if="selectedOpeningMotion === 'swing' && selectedOpening.style !== 'double'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">合页</span>
                <button v-for="side in [{ value: 'left', name: '左合页' }, { value: 'right', name: '右合页' }]" :key="side.value" type="button"
                  class="rounded-lg border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                  :class="selectedOpening.swing === side.value ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  :aria-pressed="selectedOpening.swing === side.value" @click="selectedOpening.swing = side.value">{{ side.name }}</button>
              </div>
              <div v-if="selectedOpeningMotion === 'swing'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">方向</span>
                <button v-for="side in [{ value: 1, name: '内开' }, { value: -1, name: '外开' }]" :key="side.value" type="button"
                  class="rounded-lg border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                  :class="selectedOpening.flip === side.value ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  :aria-pressed="selectedOpening.flip === side.value" @click="selectedOpening.flip = side.value">{{ side.name }}</button>
              </div>
              <div v-if="selectedOpeningMotion === 'slide'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">方向</span>
                <button v-for="side in [{ value: 'left', name: '向左滑' }, { value: 'right', name: '向右滑' }]" :key="side.value" type="button"
                  class="rounded-lg border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                  :class="selectedOpening.swing === side.value ? 'border-primary/50 bg-primary/15 text-primary' : 'border-border bg-surface-alt text-muted hover:text-on-surface'"
                  :aria-pressed="selectedOpening.swing === side.value" @click="selectedOpening.swing = side.value">{{ side.name }}</button>
              </div>
              <div class="mt-3 pt-3 border-t border-border/60 space-y-1.5">
                <label v-if="selectedOpening.kind === 'door' && selectedOpening.style !== 'sliding'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">门扇</span>
                  <UiSelect v-model="selectedOpening.panelTexture" :options="openingPanelTextureOptions" class="flex-1 min-w-0" aria-label="门扇材质" />
                </label>
                <div v-if="selectedOpening.kind === 'door' && selectedOpening.style !== 'sliding' && selectedOpening.panelTexture !== 'glass'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">门扇色</span>
                  <input :value="openingPanelColor(selectedOpening)" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="门扇颜色"
                    @input="selectedOpening.panelColor = $event.target.value" />
                  <button type="button" class="ml-auto flex items-center gap-1 text-[10px] text-faint hover:text-on-surface" title="恢复材质默认色" @click="selectedOpening.panelColor = ''">
                    <span class="material-symbols-outlined text-sm" aria-hidden="true">restart_alt</span>默认色
                  </button>
                </div>
                <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">{{ selectedOpening.kind === 'door' ? '门框色' : '窗框色' }}</span>
                  <input :value="openingFrameColor(selectedOpening)" type="color" class="w-7 h-6 rounded cursor-pointer" :aria-label="selectedOpening.kind === 'door' ? '门框颜色' : '窗框颜色'"
                    @input="selectedOpening.frameColor = $event.target.value" />
                  <button type="button" class="ml-auto flex items-center gap-1 text-[10px] text-faint hover:text-on-surface" title="恢复默认框色" @click="selectedOpening.frameColor = ''">
                    <span class="material-symbols-outlined text-sm" aria-hidden="true">restart_alt</span>默认色
                  </button>
                </div>
                <div v-if="selectedOpening.kind === 'window' || selectedOpening.style === 'sliding' || selectedOpening.panelTexture === 'glass'" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">玻璃色</span>
                  <input :value="selectedOpening.glassColor || '#cfeaff'" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="玻璃颜色"
                    @input="selectedOpening.glassColor = $event.target.value" />
                  <button type="button" class="ml-auto flex items-center gap-1 text-[10px] text-faint hover:text-on-surface" title="恢复默认玻璃色" @click="selectedOpening.glassColor = ''">
                    <span class="material-symbols-outlined text-sm" aria-hidden="true">restart_alt</span>默认色
                  </button>
                </div>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">宽</span>
                <input v-model.number="selectedOpening.width" type="number" min="30" :max="Math.max(30, selectedOpeningWallLen)" step="5"
                  class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="门窗宽度（厘米）" @change="normalizeOpening" />
                <span class="text-[10px] text-faint">cm</span>
                <span class="ml-auto text-[10px] text-faint tabular-nums">墙长 {{ (selectedOpeningWallLen / 100).toFixed(2) }} m</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">高</span>
                <input v-model.number="selectedOpening.height" type="number" min="60" max="320" step="5"
                  class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="门窗高度（厘米）" @change="normalizeOpening" />
                <span class="text-[10px] text-faint">cm</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">沿墙</span>
                <input v-model.number="selectedOpening.offset" type="number" min="0" :max="Math.max(0, selectedOpeningWallLen - (selectedOpening.width || 0))" step="1"
                  class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="门窗距墙起点距离（厘米）" @change="normalizeOpening" />
                <span class="text-[10px] text-faint">cm</span>
                <span class="ml-auto text-[10px] text-faint">可直接拖动门窗沿墙移动</span>
              </div>
            </div>
          </section>

          <!-- 选中房间 -->
          <section v-if="selectedRoom" class="rounded-xl border border-border/80 bg-surface-alt/40 p-3">
            <header class="flex items-center gap-1.5 mb-2.5">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">door_front</span>
              <h2 class="min-w-0 flex-1 truncate text-xs font-body font-semibold text-on-surface">房间 · {{ selectedRoom.name }}</h2>
              <button type="button" class="flex items-center justify-center w-6 h-6 rounded-md text-muted hover:text-error transition-colors" title="删除房间" aria-label="删除房间" @click="deleteSelectedRoom">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </header>
            <div class="space-y-1.5">
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">名称</span>
                <input v-model="selectedRoom.name" type="text" class="flex-1 min-w-0 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="房间名称" />
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">标记色</span>
                <input v-model="selectedRoom.color" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="房间标记颜色" />
                <span class="ml-auto text-[10px] text-faint">用于房间底板着色</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">地板色</span>
                <input v-model="selectedRoom.floorColor" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="房间地板颜色" />
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">地板</span>
                <UiSelect v-model="selectedRoom.floorTexture" :options="floorTextureOptions" class="flex-1 min-w-0" aria-label="房间地板材质" />
              </label>
              <div class="flex items-center gap-1.5 pl-[3.25rem]">
                <button type="button" class="flex items-center gap-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-[11px] font-body text-muted hover:text-primary hover:border-primary/40 transition-colors" title="从墙自动生成房间轮廓" @click="fillRoomFromWalls">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">auto_fix_high</span>墙填充
                </button>
              </div>
            </div>
          </section>

          <!-- 选中灯光 -->
          <section v-if="selectedLight" class="rounded-xl border border-border/80 bg-surface-alt/40 p-3">
            <header class="flex items-center gap-1.5 mb-2.5">
              <span class="material-symbols-outlined text-sm text-amber-500" aria-hidden="true">lightbulb</span>
              <h2 class="min-w-0 flex-1 truncate text-xs font-body font-semibold text-on-surface">灯光</h2>
              <button type="button" class="flex items-center justify-center w-6 h-6 rounded-md text-muted hover:text-error transition-colors" title="删除灯光" aria-label="删除灯光" @click="deleteSelectedLight">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>
              </button>
            </header>
            <div class="space-y-1.5">
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">位置</span>
                <label class="flex items-center gap-1">
                  <span class="text-[10px] text-faint">X</span>
                  <input v-model.number="selectedLight.x" type="number" min="0" :max="doc.canvas.w" step="1"
                    class="w-14 px-1.5 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                    aria-label="灯光 X 坐标（厘米）" />
                </label>
                <label class="flex items-center gap-1">
                  <span class="text-[10px] text-faint">Y</span>
                  <input v-model.number="selectedLight.y" type="number" min="0" :max="doc.canvas.h" step="1"
                    class="w-14 px-1.5 py-0.5 rounded-md border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                    aria-label="灯光 Y 坐标（厘米）" />
                </label>
                <span class="ml-auto text-[10px] text-faint">cm</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">类型</span>
                <UiSelect v-model="selectedLight.type" :options="lightTypeOptions" class="flex-1 min-w-0" aria-label="灯光类型" />
                <input v-model="selectedLight.color" type="color" class="w-7 h-6 shrink-0 rounded cursor-pointer" aria-label="灯光颜色" />
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">关联实体</span>
                <UiSelect v-model="selectedLight.entityId" :options="lightEntityOptions" class="flex-1 min-w-0" aria-label="关联 Home Assistant 灯实体" />
                <button v-if="selectedLight.entityId" type="button" class="shrink-0 flex items-center justify-center w-6 h-6 rounded-md border border-border bg-surface-alt text-muted hover:text-primary transition-colors" title="切换关联的 HA 灯" aria-label="切换关联的 HA 灯" @click="toggleLightEntity(selectedLight)">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">power_settings_new</span>
                </button>
              </div>
              <p v-if="selectedLight.entityId" class="pl-[3.25rem] text-[10px] font-body" :class="selectedLightEntity && isOn(selectedLightEntity) ? 'text-primary' : 'text-muted'">
                HA {{ selectedLightEntity ? (isOn(selectedLightEntity) ? '开启' : '关闭') : '等待状态' }}
              </p>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">亮度</span>
                <input v-model.number="selectedLight.intensity" type="range" min="0.2" max="4" step="0.05" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'灯光亮度 ' + selectedLight.intensity.toFixed(2)" />
                <span class="w-8 shrink-0 text-right tabular-nums">{{ selectedLight.intensity.toFixed(1) }}</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">范围</span>
                <input v-model.number="selectedLight.range" type="range" min="2" max="12" step="0.5" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'灯光范围 ' + selectedLight.range.toFixed(1) + ' 米'" />
                <span class="w-9 shrink-0 text-right tabular-nums">{{ selectedLight.range.toFixed(1) }}m</span>
              </label>
              <template v-if="selectedLight.type === 'strip'">
                <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">长度</span>
                  <input v-model.number="selectedLight.length" type="range" min="1" max="12" step="0.25" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'灯带长度 ' + selectedLight.length.toFixed(1) + ' 米'" />
                  <span class="w-8 shrink-0 text-right tabular-nums">{{ selectedLight.length.toFixed(1) }}m</span>
                </label>
                <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                  <span class="w-11 shrink-0">方向</span>
                  <input v-model.number="selectedLight.rotation" type="range" min="0" max="180" step="5" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'灯带方向 ' + selectedLight.rotation + ' 度'" />
                  <span class="w-8 shrink-0 text-right tabular-nums">{{ selectedLight.rotation }}°</span>
                </label>
              </template>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">高度</span>
                <input v-model.number="selectedLight.height" type="range" min="1.8" max="3.8" step="0.1" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'灯光高度 ' + selectedLight.height.toFixed(1) + ' 米'" />
                <span class="w-9 shrink-0 text-right tabular-nums">{{ selectedLight.height.toFixed(1) }}m</span>
              </label>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted cursor-pointer">
                <input v-model="selectedLight.enabled" type="checkbox" class="accent-primary" aria-label="启用灯光" />
                <span>参与渲染</span>
              </label>
            </div>
          </section>

          <!-- 场景：地面与墙面（实时生效） -->
          <details ref="floorSettingsSection" class="rounded-xl border border-border/80 bg-surface-alt/40 px-3 py-2" open>
            <summary class="cursor-pointer select-none flex items-center gap-1.5 text-[11px] font-body font-semibold text-on-surface">
              <span class="material-symbols-outlined text-sm text-info" aria-hidden="true">texture</span>地面与墙面
            </summary>
            <div class="mt-2.5 space-y-1.5">
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">地面</span>
                <input v-model="floor.floorColor" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="地板颜色" />
                <UiSelect v-model="floor.floorTexture" :options="floorTextureOptions" class="flex-1 min-w-0" aria-label="地板纹理" />
              </div>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">厚度</span>
                <input v-model.number.lazy="floor.floorThickness" type="number" min="0.1" max="100" step="0.1"
                  class="w-20 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="地板厚度，单位厘米" @change="normalizeFloorThickness" />
                <span class="text-[10px] text-faint">cm，向下延伸</span>
              </label>
              <div class="flex items-center gap-1 pl-[3.25rem]">
                <button type="button" class="flex items-center gap-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-[11px] font-body text-muted hover:text-primary hover:border-primary/40 transition-colors" :title="floor.floorEnabled === false ? '绘制地板轮廓' : '重新绘制地板轮廓'" @click="tool = 'floor'">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">draw</span>{{ floor.floorPoly ? '重画轮廓' : '绘制轮廓' }}
                </button>
                <button v-if="floor.floorEnabled !== false" type="button" class="flex items-center gap-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-[11px] font-body text-muted hover:text-error hover:border-error/40 transition-colors" title="删除地板" @click="deleteFloor">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">delete</span>删除地板
                </button>
                <button v-else type="button" class="flex items-center gap-1 px-2 py-1 rounded-lg border border-border bg-surface-alt text-[11px] font-body text-muted hover:text-primary hover:border-primary/40 transition-colors" title="恢复整个画布地板" @click="restoreFloor">
                  <span class="material-symbols-outlined text-sm" aria-hidden="true">restore</span>恢复地板
                </button>
              </div>
              <div v-if="floor.floorPoly && floor.floorPoly.length >= 3" class="flex items-center gap-1.5 text-[11px] font-body text-muted pt-1">
                <span class="w-11 shrink-0">面积</span>
                <input :value="floorDims.area" type="number" min="0.2" max="2000" step="0.1"
                  class="w-20 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="地板面积（平方米），按比例缩放轮廓" @change="setFloorArea($event.target.value)" />
                <span class="text-[10px] text-faint">㎡</span>
                <span class="ml-auto text-[10px] text-faint tabular-nums">周长 {{ floorDims.perimeter.toFixed(2) }} m</span>
              </div>
              <div v-if="floor.floorPoly && floor.floorPoly.length >= 3" class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">外框</span>
                <span class="tabular-nums">{{ floorDims.w.toFixed(2) }} × {{ floorDims.d.toFixed(2) }} m</span>
                <span class="ml-auto text-[10px] text-faint">{{ floor.floorPoly.length }} 个顶点</span>
              </div>
              <div class="flex items-center gap-1.5 text-[11px] font-body text-muted pt-1">
                <span class="w-11 shrink-0">墙面</span>
                <input v-model="floor.wallColor" type="color" class="w-7 h-6 rounded cursor-pointer" aria-label="墙面颜色" />
                <UiSelect v-model="floor.wallTexture" :options="wallTextureOptions" class="flex-1 min-w-0" aria-label="墙面材质" />
              </div>
              <label class="flex items-center gap-1.5 text-[11px] font-body text-muted">
                <span class="w-11 shrink-0">透明</span>
                <input v-model.number="floor.wallOpacity" type="range" min="0.08" max="1" step="0.02" class="flex-1 min-w-0 accent-primary cursor-pointer" :aria-label="'墙体不透明度 ' + Math.round(floor.wallOpacity * 100) + '%'" />
                <span class="w-8 shrink-0 text-right tabular-nums">{{ Math.round(floor.wallOpacity * 100) }}%</span>
              </label>
            </div>
          </details>

          <!-- 画布尺寸 -->
          <details class="rounded-xl border border-border/80 bg-surface-alt/40 px-3 py-2">
            <summary class="cursor-pointer select-none flex items-center gap-1.5 text-[11px] font-body font-semibold text-on-surface">
              <span class="material-symbols-outlined text-sm text-muted" aria-hidden="true">aspect_ratio</span>画布尺寸
            </summary>
            <div class="mt-2.5 flex flex-wrap items-center gap-2 text-[11px] font-body text-muted">
              <label class="flex items-center gap-1">
                <span>宽</span>
                <input v-model.number="doc.canvas.w" type="number" min="400" max="4000" step="10" class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="画布宽度" />
              </label>
              <label class="flex items-center gap-1">
                <span>高</span>
                <input v-model.number="doc.canvas.h" type="number" min="300" max="3000" step="10" class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="画布高度" />
              </label>
              <label class="flex items-center gap-1">
                <span>网格</span>
                <input v-model.number="doc.canvas.grid" type="number" min="5" max="100" step="5" class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface" aria-label="网格步进（厘米），同时用于网格吸附" title="网格步进（厘米），吸附开关为「网格」时生效" />
                <span class="text-[10px] text-faint">cm</span>
              </label>
            </div>
            <div class="flex flex-wrap items-center gap-2 mt-1">
            </div>
            <div class="flex flex-wrap items-center gap-2 mt-2">
              <span class="text-[11px] font-body text-muted">模型方向</span>
              <button
                type="button"
                class="flex items-center gap-1 rounded-lg border border-border bg-surface-alt px-2 py-1 text-[11px] font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                title="逆时针旋转整层模型 90°" @click="rotateModel(-90)">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_90_degrees_ccw</span>逆时针 90°
              </button>
              <button
                type="button"
                class="flex items-center gap-1 rounded-lg border border-border bg-surface-alt px-2 py-1 text-[11px] font-body text-muted hover:text-on-surface transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                title="顺时针旋转整层模型 90°" @click="rotateModel(90)">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_90_degrees_cw</span>顺时针 90°
              </button>
              <label class="flex items-center gap-1 text-[11px] font-body text-muted">
                <span>角度</span>
                <input
                  v-model.number="modelAngle" type="number" min="-180" max="180" step="15"
                  class="w-14 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="模型旋转角度（度），正数顺时针" @keydown.enter.prevent="rotateModel(modelAngle)" />
                <span class="text-[10px] text-faint">°</span>
              </label>
              <button
                type="button"
                class="flex items-center gap-1 rounded-lg border border-primary/40 bg-primary/10 px-2 py-1 text-[11px] font-body font-medium text-primary hover:bg-primary/20 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                title="按输入角度旋转整层模型（围绕模型中心）" @click="rotateModel(modelAngle)">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">rotate_right</span>旋转
              </button>
            </div>
            <div class="flex flex-wrap items-center gap-2 mt-1">
              <span class="text-[11px] font-body text-muted">坐标系 0 点</span>
              <label class="flex items-center gap-1 text-[11px] font-body text-muted">
                <span class="text-[10px] text-faint">X</span>
                <input
                  v-model.number="doc.canvas.origin.x" type="number" min="0" :max="doc.canvas.w" step="1"
                  class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="坐标系原点 X（厘米）" />
              </label>
              <label class="flex items-center gap-1 text-[11px] font-body text-muted">
                <span class="text-[10px] text-faint">Y</span>
                <input
                  v-model.number="doc.canvas.origin.y" type="number" min="0" :max="doc.canvas.h" step="1"
                  class="w-16 px-2 py-1 rounded-lg border border-border bg-surface-alt text-xs font-body text-on-surface tabular-nums"
                  aria-label="坐标系原点 Y（厘米）" />
              </label>
              <span class="text-[10px] text-faint">cm · 编辑态可直接拖动三轴</span>
              <button
                type="button"
                class="ml-auto flex items-center gap-1 rounded-lg border border-primary/40 bg-primary/10 px-2 py-1 text-[11px] font-body font-medium text-primary hover:bg-primary/20 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
                title="把当前楼层所有对象（墙/房间/地板/家具/灯光/设备）整体平移到画布正中" @click="centerModel">
                <span class="material-symbols-outlined text-sm" aria-hidden="true">center_focus_strong</span>模型居中
              </button>
            </div>
          </details>
        </div>

        <!-- 渲染：光照 / 阴影 -->
        <div v-else class="flex-1 min-h-0 overflow-y-auto overscroll-contain p-3" @focusin.capture="pushHistory">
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
        </div>
      </aside>

      <!-- 面板收起后的展开把手 -->
      <button
        v-if="editMode && dockCollapsed"
        type="button"
        class="hidden lg:flex w-9 shrink-0 flex-col items-center justify-center gap-1 border-l border-border bg-surface/40 text-muted hover:text-primary transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
        title="展开编辑面板" aria-label="展开编辑面板" @click="dockCollapsed = false"
      >
        <span class="material-symbols-outlined text-base" aria-hidden="true">left_panel_open</span>
        <span class="text-[10px] font-body [writing-mode:vertical-rl]">面板</span>
      </button>

      <!-- 查看态：设备控制面板（浮在 3D 场景上，不占画布宽度，背景保持整页铺满） -->
      <section v-if="!editMode" class="hidden lg:flex absolute right-0 top-0 bottom-0 z-10 w-[21rem] xl:w-[23rem] flex-col min-h-0 bg-background/75 backdrop-blur-md border-l border-border/60">
        <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain p-4">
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
        <button
          v-if="contextMenu.key || multiKeys.length"
          role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-on-surface hover:bg-surface-alt" @click="ctxCopy"
        >
          <span class="material-symbols-outlined text-base" aria-hidden="true">content_paste</span>复制到剪贴板
          <span class="ml-auto text-[10px] text-faint">Ctrl+C</span>
        </button>
        <button
          v-if="clipboard"
          role="menuitem" class="w-full flex items-center gap-2.5 px-3 py-1.5 text-on-surface hover:bg-surface-alt" @click="ctxPaste"
        >
          <span class="material-symbols-outlined text-base" aria-hidden="true">content_paste_go</span>粘贴
          <span class="ml-auto text-[10px] text-faint">Ctrl+V</span>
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
import { useRoute } from 'vue-router'
const route = useRoute()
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
import { parseDoc, defaultFloor, placementFromDevice, clamp, uid, snapWallPts, furnitureFromCatalog, OPENING_STYLES, openingSpec, LIGHT_TYPE_PRESETS, TEXTURE_PRESETS, FLOOR_TEXTURE_PRESETS, WALL_TEXTURE_PRESETS, ANIMATION_PRESETS, exportFloorplanDoc, exportFloorplanSelection, parseFloorplanImport, importFloorplanSelection } from '@/utils/floorplanDoc'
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
const pageRoot = ref(null)
const displayHeight = ref(0)                 // 查看态整页高度（到视口底部）
// 查看态整页铺满：横向出血到视口边缘，高度按根节点实际顶部位置算到视口底部，
// 背景（3D 场景渐变）不再被页面内边距和卡片容器框住。
const viewBleedStyle = computed(() => {
  if (editMode.value) return null
  // 原生内嵌：舞台就是 WebView 视口（main 在 CSS 里 fixed inset:0），撑满即可，不做 vw/dvh 出血
  if (embedMode.value) return { width: '100%', height: '100%' }
  return {
    width: '100vw',
    marginLeft: 'calc(50% - 50vw)',
    height: (displayHeight.value || 0) > 0 ? displayHeight.value + 'px' : 'calc(100dvh - 12rem)',
  }
})
function syncDisplayHeight() {
  if (editMode.value) return
  const el = pageRoot.value
  if (!el) return
  const top = Math.max(0, el.getBoundingClientRect().top)
  displayHeight.value = Math.max(240, Math.round(window.innerHeight - top))
}
// 出血配套：抵消外包主区域的上下内边距，避免出现整页滚动条（横向 100vw 出血会吃掉滚动条宽度）
const bleedClass = computed(() => {
  if (editMode.value) return ''
  if (embedMode.value) return ''
  return (isApk ? '' : '-mt-3 md:-mt-5 ') + 'md:-mb-10'
})
const wallH = ref(2.8)                        // 画墙默认墙高（米）
const wallT = ref(0.12)                       // 画墙默认墙厚（米）
const paletteTab = ref('device')              // 编辑侧栏：device | furniture
// 编辑检查器：add 添加 / tree 对象 / props 属性 / render 渲染；收起后画布铺满
const DOCK_TABS = [
  { key: 'add', name: '添加', icon: 'add_box' },
  { key: 'tree', name: '对象', icon: 'account_tree' },
  { key: 'props', name: '属性', icon: 'tune' },
  { key: 'render', name: '渲染', icon: 'light_mode' },
]
const dockTab = ref('add')
const dockCollapsed = ref(false)
const floorSettingsSection = ref(null)
// 吸附开关（网格开关同时控制可见网格）
const SNAP_TOGGLES = [
  { key: 'grid', name: '网格', icon: 'grid_4x4', title: '网格吸附与网格显示（G）' },
  { key: 'endpoint', name: '端点', icon: 'center_focus_weak', title: '端点吸附' },
  { key: 'angle', name: '角度', icon: 'architecture', title: '角度吸附（15° 步进）' },
]
const snaps = ref({ grid: true, endpoint: true, angle: true })
const selectedFurnitureId = ref('')           // 编辑态选中家具
const selectedLightId = ref('')                // 编辑态选中灯光
const selectedWallId = ref('')                // 编辑态选中墙体
const selectedOpeningId = ref('')             // 编辑态选中门窗
// 放置门窗前选中的样式（门/窗各自记忆）
const openingStyle = ref({ door: 'single', window: 'casement' })
const selectedFloorId = ref('')               // 编辑态选中地板轮廓
const multiKeys = ref([])                     // 框选/多选对象键集合（≥2 时整组操作）
const clipboard = ref(null)                   // 复制剪贴板（选区片段，可跨楼层粘贴）
let pasteStep = 0                             // 连续粘贴的偏移次数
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
    case 'wall': return '单击起点 · 移动定方向或输入角度/长度回车落点 · 双击或回车结束'
    case 'room': return '单击落点围合 · 可输入角度/长度落点 · 双击或点回起点闭合'
    case 'door': return '选择门样式后单击墙面放置 · 选中后可在属性面板改样式/宽高'
    case 'window': return '选择窗样式后单击墙面放置 · 选中后可在属性面板改样式/宽高'
    case 'floor': return '单击起点 · 移动定方向或输入角度/长度回车落点 · 双击或点回起点闭合'
    case 'light': return '单击地面放置灯光，选中后可调整亮度、范围与高度'
    default: return '拖动移动 · 方向键微调 · F 聚焦 · G 网格 · Ctrl+C/V 复制粘贴 · 拖原点改 0 点'
  }
})

// 编辑提示可见性：光标悬停/停留在画布上才显示（悬浮式，见模板画布容器内的浮层）
const hintVisible = ref(false)

// 编辑能力门槛：仅 Web 端桌面可编辑（APK 触屏 / 窄屏不出现编辑入口）
function computeCanEdit() {
  if (isApk) return false
  return !(window.matchMedia('(pointer: coarse)').matches || window.innerWidth < 768)
}
const canEdit = ref(computeCanEdit())
function onResize() {
  canEdit.value = computeCanEdit()
  if (!canEdit.value && editMode.value) toggleEdit()
  syncDisplayHeight()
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
  if (editMode.value) {                   // 进入编辑：展开检查器并回到「添加」页
    dockTab.value = 'add'
    dockCollapsed.value = false
  }
}
// 查看 ⇄ 编辑切换：布局类与负边距变化后重新计算整页高度
watch(editMode, async () => {
  await nextTick()
  syncDisplayHeight()
})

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
  // 原地写回，保持 canvas / floors 容器引用稳定，避免整棵组件树与 3D 场景被当成「新对象」重建
  if (parsed.canvas) Object.assign(doc.canvas, parsed.canvas)
  if (Array.isArray(parsed.floors) && parsed.floors.length) {
    doc.floors.splice(0, doc.floors.length, ...parsed.floors)
  }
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
// 3D 画布挂载开关：文档拉取完成前显示占位，避免闪现默认空地板
const loaded = ref(false)

async function loadDoc() {
  try {
    const { data } = await getPrefs()
    const parsed = parseDoc(data?.floorplan_doc || '')
    Object.assign(doc, parsed)
    floorIdx.value = 0
  } catch { /* 后端离线：用默认文档 */ }
  loaded.value = true
}

// 文档任意变化 → 800ms 防抖保存
watch(doc, () => {
  if (!loaded.value) return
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
  // 原生内嵌：设备面板是原生的，点模型只通知宿主（id + 平面坐标，供镜头聚焦）
  if (embedMode) {
    try { window.FpNative && window.FpNative.tap(dev.id, String(Math.round(dev.x)), String(Math.round(dev.y))) } catch (e) { /* ignore */ }
    return
  }
  if (editMode.value) {
    multiKeys.value = []
    selectedId.value = dev.id; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''; selectedLightId.value = ''; selectedFloorId.value = ''; selectedOpeningId.value = ''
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
    selectedOpeningId.value = ''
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
  selectedOpeningId.value = ''
}
function onWallMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onRoomMoved() { /* 位置已写入文档，深监听自动保存 */ }
function onBlankClick() {
  if (embedMode) {
    try { window.FpNative && window.FpNative.blank() } catch (e) { /* ignore */ }
  }
  multiKeys.value = []
  selectedRoomId.value = ''; selectedId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''; selectedFloorId.value = ''; selectedLightId.value = ''; selectedOpeningId.value = ''
}
function onFloorClick(f) {
  multiKeys.value = []
  selectedFloorId.value = f.id
  selectedId.value = ''; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedWallId.value = ''
  selectedLightId.value = ''
  selectedOpeningId.value = ''
  if (editMode.value && dockTab.value !== 'tree') {
    dockTab.value = 'props'
    dockCollapsed.value = false
    nextTick(() => floorSettingsSection.value?.scrollIntoView({ block: 'nearest' }))
  }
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

// ---- 选中门窗：所在墙总长、宽度/高度/离墙位置约束 ----
const selectedOpening = computed(() => (floor.value.openings || []).find((o) => o.id === selectedOpeningId.value) || null)
const selectedOpeningWall = computed(() => {
  const o = selectedOpening.value
  return o ? floor.value.walls.find((w) => w.id === o.wallId) || null : null
})
const selectedOpeningWallLen = computed(() => {
  const pts = selectedOpeningWall.value?.pts || []
  let total = 0
  for (let i = 0; i + 1 < pts.length; i++) total += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  return Math.round(total)
})
const OPENING_KINDS = [
  { value: 'door', name: '门', icon: 'door_front' },
  { value: 'window', name: '窗', icon: 'window' },
]
const openingPanelTextureOptions = [
  { value: 'wood', label: '原木' },
  { value: 'walnut', label: '胡桃木' },
  { value: 'white', label: '白色烤漆' },
  { value: 'black', label: '黑色烤漆' },
  { value: 'metal', label: '金属' },
  { value: 'glass', label: '玻璃' },
]
const selectedOpeningMotion = computed(() => {
  const style = selectedOpening.value?.style
  if (['single', 'double', 'security', 'casement'].includes(style)) return 'swing'
  if (['sliding', 'hanging'].includes(style)) return 'slide'
  return 'fixed'
})
const selectedOpeningState = computed(() => {
  const open = clamp(Number(selectedOpening.value?.open) || 0, 0, 1)
  if (open === 0) return '已关闭'
  if (open === 1) return '已全开'
  return `${Math.round(open * 100)}%`
})
function openingPanelColor(o) {
  if (o.panelColor) return o.panelColor
  return { wood: '#9a7b52', walnut: '#6b4a2f', white: '#f2efe9', black: '#2b2b2e', metal: '#333a44', glass: '#cfeaff' }[o.panelTexture] || '#9a7b52'
}
function openingFrameColor(o) {
  if (o.frameColor) return o.frameColor
  if (o.kind === 'window') return '#878c93'
  return { metal: '#333a44', white: '#e8e4dc', black: '#2b2b2e' }[o.panelTexture] || '#9a7b52'
}
function setOpeningKind(kind) {
  const o = selectedOpening.value
  if (!o || o.kind === kind) return
  pushHistory()
  o.kind = kind
  // 切换类型时回到该类型的默认样式与默认宽高
  const spec = openingSpec(kind)
  o.style = spec.style
  o.name = spec.name
  o.width = spec.width
  o.height = spec.height
  o.open = 0
  o.panelTexture = spec.texture || (kind === 'door' ? 'wood' : 'aluminum')
  o.panelColor = ''
  o.frameColor = ''
  o.glassColor = ''
  normalizeOpening()
}
// 约束洞口尺寸到墙体范围（宽度不能超过墙长，离墙不超过 墙长-宽）
function normalizeOpening() {
  const o = selectedOpening.value
  if (!o) return
  const total = selectedOpeningWallLen.value || 0
  o.width = Math.round(clamp(Number(o.width) || (o.kind === 'window' ? 120 : 90), 30, Math.max(30, total)))
  o.height = Math.round(clamp(Number(o.height) || (o.kind === 'window' ? 130 : 200), 60, 320))
  o.offset = Math.round(clamp(Number(o.offset) || 0, 0, Math.max(0, total - o.width)))
  o.open = clamp(Number(o.open) || 0, 0, 1)
  o.swing = o.swing === 'right' ? 'right' : 'left'
  o.flip = o.flip === -1 ? -1 : 1
}
function deleteSelectedOpening() {
  const o = selectedOpening.value
  if (!o) return
  pushHistory()
  floor.value.openings = floor.value.openings.filter((x) => x.id !== o.id)
  clearSelection()
}
function onOpeningClick(o) {
  if (!editMode.value || tool.value) return
  clearSelection()
  selectedOpeningId.value = o.id
}
function onOpeningMoved() { /* 位置已写入文档，深监听自动保存 */ }

// 选中墙体的尺寸（最后一段；两点墙即整面墙），支持直接输入段长/角度
const wallSeg = computed(() => {
  const pts = selectedWall.value?.pts || []
  if (pts.length < 2) return { lenCm: 0, angle: 0 }
  const a = pts[pts.length - 2], b = pts[pts.length - 1]
  let angle = Math.round((Math.atan2(b[1] - a[1], b[0] - a[0]) * 180) / Math.PI)
  if (angle < 0) angle += 360
  return { lenCm: Math.round(Math.hypot(b[0] - a[0], b[1] - a[1])), angle }
})
const wallTotal = computed(() => {
  const pts = selectedWall.value?.pts || []
  let total = 0
  for (let i = 0; i + 1 < pts.length; i++) total += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  return Math.round(total)
})
// 只移动末端点：长度按当前方向延伸，角度绕前一点旋转
function setWallSegLen(cm) {
  const pts = selectedWall.value?.pts || []
  if (pts.length < 2) return
  pushHistory()
  const a = pts[pts.length - 2], b = pts[pts.length - 1]
  const angle = Math.atan2(b[1] - a[1], b[0] - a[0])
  const len = clamp(Number(cm) || 0, 10, 5000)
  pts[pts.length - 1] = [a[0] + Math.cos(angle) * len, a[1] + Math.sin(angle) * len]
}
function setWallSegAngle(deg) {
  const pts = selectedWall.value?.pts || []
  if (pts.length < 2) return
  pushHistory()
  const a = pts[pts.length - 2], b = pts[pts.length - 1]
  const len = Math.hypot(b[0] - a[0], b[1] - a[1])
  const angle = ((Number(deg) || 0) * Math.PI) / 180
  pts[pts.length - 1] = [a[0] + Math.cos(angle) * len, a[1] + Math.sin(angle) * len]
}

// 地板轮廓尺寸：面积（㎡）/ 周长（m）/ 外框宽深（m），面积可输入按比例缩放
const floorDims = computed(() => {
  const poly = floor.value.floorPoly || []
  if (poly.length < 3) return { area: 0, perimeter: 0, w: 0, d: 0 }
  let twice = 0
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    twice += poly[j][0] * poly[i][1] - poly[i][0] * poly[j][1]
  }
  let perimeter = 0
  for (let i = 0; i < poly.length; i++) {
    const a = poly[i], b = poly[(i + 1) % poly.length]
    perimeter += Math.hypot(b[0] - a[0], b[1] - a[1])
  }
  const xs = poly.map((q) => q[0]), ys = poly.map((q) => q[1])
  return {
    area: Math.round((Math.abs(twice) / 20000) * 100) / 100,
    perimeter: perimeter / 100,
    w: (Math.max(...xs) - Math.min(...xs)) / 100,
    d: (Math.max(...ys) - Math.min(...ys)) / 100,
  }
})
function setFloorArea(m2) {
  const poly = floor.value.floorPoly || []
  if (poly.length < 3) return
  const current = floorDims.value.area
  const target = Math.max(0.2, Number(m2) || 0)
  if (!current || !target) return
  const scale = Math.sqrt(target / current)
  if (!isFinite(scale) || scale <= 0) return
  pushHistory()
  const cx = poly.reduce((s, q) => s + q[0], 0) / poly.length
  const cy = poly.reduce((s, q) => s + q[1], 0) / poly.length
  floor.value.floorPoly = poly.map((q) => [cx + (q[0] - cx) * scale, cy + (q[1] - cy) * scale])
}

// 绘制时的实时尺寸/吸附状态（由 3D 画布回传）
const draftInfo = ref({ active: false, count: 0, segLen: 0, angle: 0, total: 0, snap: '', tool: '' })
const draftLen = ref(1)
const draftAngle = ref('')
function onDraftChange(info) {
  draftInfo.value = info || { active: false }
  if (!draftInfo.value.active) draftAngle.value = ''
}
// 输入长度与可选角度落点；角度留空时沿当前指针方向延伸。
function commitDraftLen() {
  const len = Number(draftLen.value)
  if (!(len > 0)) return
  const angleText = String(draftAngle.value).trim()
  const angle = angleText === '' ? null : Number(angleText)
  if (angle !== null && !Number.isFinite(angle)) return
  const placed = canvas3d.value?.appendDraftSegment?.(len * 100, angle)
  if (placed) draftAngle.value = ''
}

// 多段草稿操作（画墙/房间/地板）：回退上一点 / 完成 / 取消。
// 直接调用 3D 组件暴露的方法，不经过键盘事件，触屏/鼠标也能用。
function undoDraftPoint() {
  canvas3d.value?.undoDraftPoint?.()
}
function finishDraft() {
  canvas3d.value?.finishDraft?.()
}
function cancelDraft() {
  canvas3d.value?.clearDraft?.()
}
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
  floor.value.floorEnabled = true
  selectedFloorId.value = floor.value.id
  tool.value = ''
  toast('地板轮廓已设置，可调整材质与厚度')
}
function deleteFloor() {
  if (floor.value.floorEnabled === false) return
  pushHistory()
  floor.value.floorEnabled = false
  floor.value.floorPoly = null
  selectedFloorId.value = ''
  tool.value = ''
  toast('地板已删除，可撤销或重新绘制')
}
function normalizeFloorThickness() {
  const value = Number(floor.value.floorThickness)
  floor.value.floorThickness = clamp(Number.isFinite(value) ? value : 10, 0.1, 100)
}
function restoreFloor() {
  if (floor.value.floorEnabled !== false) return
  pushHistory()
  floor.value.floorEnabled = true
  selectedFloorId.value = ''
  toast('已恢复整块地板')
}
function onOpeningPlace({ wallId, offset, kind }) {
  const style = openingStyle.value[kind] || (kind === 'door' ? 'single' : 'casement')
  const spec = openingSpec(kind, style)
  pushHistory()
  clearSelection()
  const opening = {
    id: uid('o'), wallId, offset,
    width: spec.width, height: spec.height,
    kind, style, name: spec.name,
    open: 0, swing: 'left', flip: 1,
    panelTexture: spec.texture || (kind === 'door' ? 'wood' : 'aluminum'),
    panelColor: '', frameColor: '', glassColor: '',
  }
  floor.value.openings.push(opening)
  // 放完即选中，可直接在属性面板改类型/样式/尺寸或拖动
  selectedOpeningId.value = opening.id
  dockTab.value = 'props'
  dockCollapsed.value = false
  tool.value = ''
}

// 切换门窗样式：同步默认宽高（保持离墙位置并夹到墙长内）
function setOpeningStyle(style) {
  const o = selectedOpening.value
  if (!o || o.style === style) return
  const spec = openingSpec(o.kind, style)
  if (!spec) return
  pushHistory()
  o.style = style
  o.name = spec.name
  o.width = spec.width
  o.height = spec.height
  o.panelTexture = spec.texture || (o.kind === 'door' ? 'wood' : 'aluminum')
  o.panelColor = ''
  normalizeOpening()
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
  const x = p.x
  const y = p.y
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
  const x = doc.canvas.w / 2
  const y = doc.canvas.h / 2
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

// 画布左上浮层：当前选中对象名称/图标（点击跳到属性页）
const selectionLabel = computed(() => {
  if (!editMode.value || tool.value) return ''
  if (selectedFurniture.value) return selectedFurniture.value.name
  if (selectedOpening.value) {
    const spec = openingSpec(selectedOpening.value.kind, selectedOpening.value.style)
    return `${selectedOpening.value.kind === 'door' ? '门' : '窗'} · ${spec.name}`
  }
  if (selectedRoom.value) return selectedRoom.value.name
  if (selectedWall.value) return '墙体'
  if (selectedFloorId.value) return '地板'
  if (selectedLight.value) {
    const label = lightTypeOptions.find((o) => o.value === selectedLight.value.type)?.label
    return label ? '灯光 · ' + label : '灯光'
  }
  return ''
})
const selectionIcon = computed(() => {
  if (selectedFurniture.value) return selectedFurniture.value.icon || 'chair'
  if (selectedOpening.value) return selectedOpening.value.kind === 'door' ? 'door_front' : 'window'
  if (selectedRoom.value) return 'door_front'
  if (selectedWall.value) return 'square_foot'
  if (selectedFloorId.value) return 'texture'
  if (selectedLight.value) return 'lightbulb'
  return 'tune'
})
// 选中对象（含地板/门窗）时自动切到「属性」页；对象管理器打开时保持列表不跳转
watch([selectedFurnitureId, selectedWallId, selectedRoomId, selectedLightId, selectedFloorId, selectedOpeningId], ([f, w, r, l, floorId, op]) => {
  if (!editMode.value || tool.value) return
  if ((f || w || r || l || floorId || op) && dockTab.value !== 'tree') dockTab.value = 'props'
})

// ================= 对象管理器：当前楼层对象树 =================
const ptPolyArea = (pts) => {
  let a = 0
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) a += pts[j][0] * pts[i][1] - pts[i][0] * pts[j][1]
  return Math.abs(a / 2)
}
const ptPolyLen = (pts) => {
  let p = 0
  for (let i = 0; i + 1 < pts.length; i++) p += Math.hypot(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1])
  return p
}
const selectedKey = computed(() => {
  if (selectedFurnitureId.value) return `furniture:${selectedFurnitureId.value}`
  if (selectedLightId.value) return `light:${selectedLightId.value}`
  if (selectedId.value) return `device:${selectedId.value}`
  if (selectedOpeningId.value) return `opening:${selectedOpeningId.value}`
  if (selectedWallId.value) return `wall:${selectedWallId.value}`
  if (selectedRoomId.value) return `room:${selectedRoomId.value}`
  if (selectedFloorId.value) return `floor:${selectedFloorId.value}`
  return ''
})
const treeGroups = computed(() => {
  const f = floor.value
  const nameOfDevice = (d) => items.value.find((it) => it.dev.id === d.id)?.name || '设备'
  const groups = [
    {
      key: 'furniture', label: '家具', icon: 'chair',
      rows: (f.furniture || []).map((fu) => ({
        key: `furniture:${fu.id}`,
        name: fu.name || '家具',
        icon: fu.icon || 'chair',
        meta: `${Math.round(fu.w || 0)}×${Math.round(fu.d || 0)}`,
      })),
    },
    {
      key: 'light', label: '灯光', icon: 'lightbulb',
      rows: (f.lights || []).map((light, i) => ({
        key: `light:${light.id}`,
        name: light.name || `灯光 ${i + 1}`,
        icon: 'lightbulb',
        meta: `${Number(light.height || 2.6).toFixed(1)}m`,
      })),
    },
    {
      key: 'device', label: '设备', icon: 'sensors',
      rows: (f.devices || []).map((d) => ({
        key: `device:${d.id}`,
        name: nameOfDevice(d),
        icon: d.icon || 'sensors',
        meta: '',
      })),
    },
    {
      key: 'opening', label: '门窗', icon: 'door_front',
      rows: (f.openings || []).map((o) => ({
        key: `opening:${o.id}`,
        name: o.kind === 'door' ? '门' : '窗',
        icon: o.kind === 'door' ? 'door_front' : 'window',
        meta: `${Math.round(o.width || 0)}cm`,
      })),
    },
    {
      key: 'wall', label: '墙体', icon: 'straighten',
      rows: (f.walls || []).map((w, i) => ({
        key: `wall:${w.id}`,
        name: `墙体 ${i + 1}`,
        icon: 'straighten',
        meta: `${(ptPolyLen(w.pts || []) / 100).toFixed(2)}m`,
      })),
    },
    {
      key: 'room', label: '房间', icon: 'door_front',
      rows: (f.rooms || []).map((r) => ({
        key: `room:${r.id}`,
        name: r.name || '房间',
        icon: 'door_front',
        meta: `${(ptPolyArea(r.poly || []) / 10000).toFixed(1)}㎡`,
      })),
    },
    {
      key: 'floor', label: '地板', icon: 'crop_free',
      rows: f.floorPoly && f.floorPoly.length >= 3
        ? [{ key: `floor:${f.id}`, name: '地板轮廓', icon: 'crop_free', meta: `${(ptPolyArea(f.floorPoly) / 10000).toFixed(1)}㎡` }]
        : [],
    },
  ]
  return groups.filter((g) => g.rows.length)
})
function selectTreeRow(key) {
  multiKeys.value = []
  clearSelection()
  syncSingleFromKey(key)
}
function deleteTreeRow(key) {
  clearSelection()
  syncSingleFromKey(key)
  deleteCurrentSelection()
}
// 对象在文档中的中心坐标（聚焦视角用）
function objectCenter(key) {
  const [t, id] = key.split(':')
  const f = floor.value
  if (t === 'furniture') { const o = f.furniture.find((x) => x.id === id); return o ? [o.x, o.y] : null }
  if (t === 'light') { const o = f.lights.find((x) => x.id === id); return o ? [o.x, o.y] : null }
  if (t === 'device') { const o = f.devices.find((x) => x.id === id); return o ? [o.x, o.y] : null }
  if (t === 'wall') { const o = f.walls.find((x) => x.id === id); return centroidOf(o?.pts) }
  if (t === 'room') { const o = f.rooms.find((x) => x.id === id); return centroidOf(o?.poly) }
  if (t === 'opening') {
    const o = f.openings.find((x) => x.id === id)
    const w = f.walls.find((x) => x.id === o?.wallId)
    if (!o || !w) return null
    return pointOnPolyline(w.pts || [], (o.offset || 0) + (o.width || 0) / 2)
  }
  if (t === 'floor') return centroidOf(f.floorPoly)
  return null
}
function pointOnPolyline(pts, dist) {
  let acc = 0
  for (let i = 0; i + 1 < pts.length; i++) {
    const a = pts[i], b = pts[i + 1]
    const len = Math.hypot(b[0] - a[0], b[1] - a[1])
    if (dist <= acc + len || i === pts.length - 2) {
      const t = len > 0 ? clamp((dist - acc) / len, 0, 1) : 0
      return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t]
    }
    acc += len
  }
  return centroidOf(pts)
}
function centroidOf(pts) {
  if (!pts || !pts.length) return null
  return [pts.reduce((s, q) => s + q[0], 0) / pts.length, pts.reduce((s, q) => s + q[1], 0) / pts.length]
}
function focusSelection() {
  const c = (selectedKey.value && objectCenter(selectedKey.value)) || null
  if (!c) { canvas3d.value?.zoomToFit?.(); return }
  canvas3d.value?.focusOn?.(c[0], c[1])
}
function focusTreeRow(key) {
  selectTreeRow(key)
  const c = objectCenter(key)
  if (c) { canvas3d.value?.focusOn?.(c[0], c[1]); dockTab.value = 'tree' }
}

// 3D 预览回传的可用部位：{ 家具id: [{ key, label }] }，用于分部位材质编辑
const furniturePartsMap = ref({})
function onFurnitureParts(map) { furniturePartsMap.value = map || {} }
const selectedFurnitureParts = computed(() => {
  const fu = selectedFurniture.value
  return fu ? (furniturePartsMap.value[fu.id] || []) : []
})

// 壁挂电视寸值（英寸）：16:9 比例下对角线 = sqrt(w²+h²)，1英寸=2.54cm。
// 正向：inch → w×h（cm）：w = inch*2.54*16/sqrt(16²+9²)，h = inch*2.54*9/sqrt(16²+9²)
// 反向：w×h → inch：inch = sqrt(w²+h²)/2.54
const TV_RATIO = { w: 16, h: 9 }
const TV_RATIO_DIAG = Math.sqrt(TV_RATIO.w * TV_RATIO.w + TV_RATIO.h * TV_RATIO.h)
const tvInch = computed(() => {
  const fu = selectedFurniture.value
  if (!fu || fu.catalogId !== 'wall_tv') return 0
  return Math.round(Math.sqrt(fu.w * fu.w + fu.h * fu.h) / 2.54)
})
function onTvInchChange(e) {
  const fu = selectedFurniture.value
  if (!fu || fu.catalogId !== 'wall_tv') return
  const inch = Math.max(24, Math.min(100, Number(e.target.value) || 55))
  fu.w = Math.round(inch * 2.54 * TV_RATIO.w / TV_RATIO_DIAG)
  fu.h = Math.round(inch * 2.54 * TV_RATIO.h / TV_RATIO_DIAG)
}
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
  const x = p.x
  const y = p.y
  const fu = furnitureFromCatalog(drag.item, x, y)
  clearSelection()
  floor.value.furniture.push(fu)
  selectedFurnitureId.value = fu.id
}
function onFurnitureAdd(item) {
  const x = doc.canvas.w / 2
  const y = doc.canvas.h / 2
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
  selectedOpeningId.value = ''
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

// 拆分多段墙：把一根 L 形/折线墙（pts 数组 ≥3 个点）按每两点一段拆成独立直墙。
// 拆分后每段可单独选中/删除；原墙挂着的门窗洞口保留在原墙位置（不迁移，洞口按墙 Id 关联）。
function splitSelectedWall() {
  const wall = selectedWall.value
  if (!wall || !wall.pts || wall.pts.length < 3) return
  pushHistory()
  const i = floor.value.walls.findIndex((w) => w.id === wall.id)
  if (i < 0) return
  // 按每相邻两点拆成独立直墙，继承原墙的高/厚
  const segments = []
  for (let j = 0; j + 1 < wall.pts.length; j++) {
    segments.push({
      id: uid('w'),
      pts: [wall.pts[j], wall.pts[j + 1]],
      h: wall.h,
      t: wall.t,
    })
  }
  // 用拆分后的多段替换原墙（保持数组位置不变）
  floor.value.walls.splice(i, 1, ...segments)
  // 原墙挂着的门窗洞口迁移到拆分后的第一段（按 wallId 关联，避免洞口丢失）。
  // 精确按洞口位置匹配对应段较复杂，这里简单迁到第一段（用户可在拆分后移动洞口）。
  const oldId = wall.id
  const firstId = segments[0].id
  for (const o of floor.value.openings) {
    if (o.wallId === oldId) o.wallId = firstId
  }
  // 取消选中（拆分后原墙 Id 已不存在）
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
  deleteFloor()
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

// ================= 导入 / 导出 =================
// 浏览器触发 JSON 下载
function downloadJson(obj, filename) {
  const blob = new Blob([JSON.stringify(obj, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

// 导出整图
function exportDocJson() {
  const data = exportFloorplanDoc(doc)
  downloadJson(data, `floorplan-${new Date().toISOString().slice(0, 10)}.json`)
  toast('已导出整图 JSON')
}

// 导出选区（当前选中的家具/墙/灯光/设备，作为可复用片段）
function exportSelectionJson() {
  const keys = multiKeys.value.length >= 2
    ? multiKeys.value.slice()
    : selectedFurnitureId.value ? [`furniture:${selectedFurnitureId.value}`]
    : selectedWallId.value ? [`wall:${selectedWallId.value}`]
    : selectedLightId.value ? [`light:${selectedLightId.value}`]
    : []
  if (!keys.length) { toast('请先选中要导出的对象'); return }
  const data = exportFloorplanSelection(floor.value, keys)
  const count = (data.floor.furniture.length + data.floor.walls.length + data.floor.lights.length + data.floor.devices.length + (data.floor.rooms || []).length)
  if (!count) { toast('选区中没有可导出的对象'); return }
  downloadJson(data, `floorplan-selection-${new Date().toISOString().slice(0, 10)}.json`)
  toast(`已导出 ${count} 个对象片段`)
}

// 导入文件：整图替换当前文档；选区片段追加到当前楼层
async function importDocFile(file) {
  let text = ''
  try { text = await file.text() } catch { toast('读取文件失败'); return }
  const data = parseFloorplanImport(text)
  if (!data) { toast('文件不是有效的户型图 JSON'); return }

  // 整图：整体替换（画布 + 全部楼层）
  if (data.kind === 'stickykee.floorplan' || (Array.isArray(data.floors) && data.canvas)) {
    if (!window.confirm('导入整图将覆盖当前户型，确认继续？')) return
    pushHistory()
    if (data.canvas) doc.canvas = data.canvas
    if (Array.isArray(data.floors) && data.floors.length) {
      doc.floors = data.floors
      floorIdx.value = 0
    }
    toast('整图导入完成')
    return
  }

  // 选区片段：追加到当前楼层，落点取画布中心
  pushHistory()
  const pos = { x: doc.canvas.w / 2, y: doc.canvas.h / 2 }
  const placed = importFloorplanSelection(floor.value, data, pos)
  const count = placed.furniture.length + placed.walls.length + placed.lights.length + placed.devices.length + (placed.rooms || []).length
  if (!count) { toast('片段中没有可导入的对象'); return }
  toast(`已导入 ${count} 个对象`)
}

// ---- 通用 3D 模型文件导入（glTF/GLB/OBJ）----
// 把本地模型文件读成 dataURL 写入当前家具的 model 字段：
// 3D 层 watch 会检测 modelKey 变化并自动重建加载，无需手动刷新、切换楼层。
// dataURL 随户型图文档一起保存/导出（与背景底图一致）；为控制文档体积限制单文件大小。
const modelFileEl = ref(null)
const MAX_MODEL_BYTES = 8 * 1024 * 1024

function pickModelFile() { modelFileEl.value?.click() }
function isDataUrl(s) { return typeof s === 'string' && s.startsWith('data:') }

function readFileAsDataUrl(file) {
  return new Promise((resolve, reject) => {
    const r = new FileReader()
    r.onload = () => resolve(r.result)
    r.onerror = () => reject(r.error || new Error('read error'))
    r.readAsDataURL(file)
  })
}

function clearModelField(kind) {
  const fu = selectedFurniture.value
  if (!fu || !fu.model) return
  if (kind === 'gltf') fu.model.gltf = undefined
  else if (kind === 'obj') fu.model.obj = undefined
  else if (kind === 'mtl') fu.model.mtl = undefined
}

async function importModelFile(e) {
  const file = e.target.files?.[0]
  e.target.value = '' // 允许重复选择同一文件
  if (!file || !selectedFurniture.value) return
  if (file.size > MAX_MODEL_BYTES) { toast('模型文件过大（超过 8 MB）'); return }
  const name = (file.name || '').toLowerCase()
  const fu = selectedFurniture.value
  if (!fu.model) fu.model = {}
  try {
    const dataUrl = await readFileAsDataUrl(file)
    if (name.endsWith('.glb') || name.endsWith('.gltf')) {
      fu.model.gltf = dataUrl
      fu.model.obj = undefined
      fu.model.mtl = undefined
      toast('已导入 glTF 模型')
    } else if (name.endsWith('.obj')) {
      fu.model.obj = dataUrl
      fu.model.gltf = undefined
      fu.model.mtl = undefined
      toast('已导入 OBJ 模型')
    } else {
      toast('仅支持 .glb / .gltf / .obj 格式')
    }
  } catch {
    toast('读取模型文件失败')
  }
}

// 切换模型锁定：支持家具/灯光/设备/门窗/墙体/房间/地板，锁定后 3D 编辑态不可拖动/旋转/平移
const LOCK_KIND_LABELS = { furniture: '模型', light: '灯光', device: '设备', opening: '门窗', wall: '墙体', room: '房间', floor: '地板' }
function toggleLock({ kind, id } = {}) {
  const f = floor.value
  if (!f) return
  const list = kind === 'furniture' ? f.furniture
    : kind === 'light' ? f.lights
      : kind === 'device' ? f.devices
        : kind === 'opening' ? f.openings
          : kind === 'wall' ? f.walls
            : kind === 'room' ? f.rooms
              : null
  const target = kind === 'floor' ? f : (list || []).find((x) => x.id === id)
  if (!target) return
  pushHistory()
  target.locked = !target.locked
  const label = LOCK_KIND_LABELS[kind] || '对象'
  toast(target.locked ? `已锁定${label}（不可拖动）` : `已解锁${label}`)
}

// ================= 编辑：统一删除 / 清除选择 / 复制 =================
function deleteCurrentSelection() {
  if (multiKeys.value.length >= 2) { deleteMulti(); return }
  if (selectedId.value) { deleteSelected(); return }
  if (selectedWallId.value) { deleteSelectedWall(); return }
  if (selectedRoomId.value) { deleteSelectedRoom(); return }
  if (selectedFurnitureId.value) { deleteSelectedFurniture(); return }
  if (selectedLightId.value) { deleteSelectedLight(); return }
  if (selectedOpeningId.value) { deleteSelectedOpening(); return }
  if (selectedFloorId.value) deleteSelectedFloorShape()
}
function clearSelection() {
  selectedId.value = ''
  selectedWallId.value = ''
  selectedRoomId.value = ''
  selectedFurnitureId.value = ''
  selectedLightId.value = ''
  selectedOpeningId.value = ''
  selectedFloorId.value = ''
  multiKeys.value = []
}
// 复制当前选中（家具 / 墙），偏移 28px 并选中新对象
function duplicateSelection() {
  if (selectedLight.value) {
    const light = selectedLight.value
    const clone = JSON.parse(JSON.stringify(light))
    clone.id = uid('light')
    clone.x = light.x + 28
    clone.y = light.y + 28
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
    clone.x = fu.x + 28
    clone.y = fu.y + 28
    pushHistory()
    floor.value.furniture.push(clone)
    clearSelection()
    selectedFurnitureId.value = clone.id
    return
  }
  if (selectedWall.value) {
    const w = selectedWall.value
    pushHistory()
    const newId = uid('w')
    const clone = { id: newId, pts: w.pts.map((p) => [p[0] + 28, p[1] + 28]), h: w.h, t: w.t }
    floor.value.walls.push(clone)
    // 连带复制墙上门窗，保持墙面结构完整
    for (const o of floor.value.openings.filter((x) => x.wallId === w.id)) {
      const c = JSON.parse(JSON.stringify(o))
      c.id = uid('o'); c.wallId = newId
      floor.value.openings.push(c)
    }
    clearSelection()
    selectedWallId.value = newId
    return
  }
  toast('选中家具或墙体后可复制')
}

// ================= 复制 / 粘贴（Ctrl+C / Ctrl+V，可跨楼层） =================
function selectionKeysForCopy() {
  if (multiKeys.value.length >= 2) return multiKeys.value.slice()
  if (selectedFurnitureId.value) return [`furniture:${selectedFurnitureId.value}`]
  if (selectedWallId.value) return [`wall:${selectedWallId.value}`]
  if (selectedLightId.value) return [`light:${selectedLightId.value}`]
  if (selectedId.value) return [`device:${selectedId.value}`]
  if (selectedRoomId.value) return [`room:${selectedRoomId.value}`]
  return []
}
function copySelection() {
  const keys = selectionKeysForCopy()
  if (!keys.length) { toast('请先选中要复制的对象'); return }
  const data = exportFloorplanSelection(floor.value, keys)
  const count = data.floor.furniture.length + data.floor.walls.length + data.floor.lights.length
    + data.floor.devices.length + data.floor.rooms.length
  if (!count) { toast('选中对象不支持复制'); return }
  clipboard.value = data
  pasteStep = 0
  toast(`已复制 ${count} 个对象`)
}
function pasteClipboard() {
  if (!clipboard.value) { toast('剪贴板为空，先按 Ctrl+C 复制'); return }
  pushHistory()
  pasteStep += 1
  const offset = 28 * pasteStep
  const pos = { x: (clipboard.value.anchor?.x || 0) + offset, y: (clipboard.value.anchor?.y || 0) + offset }
  const placed = importFloorplanSelection(floor.value, clipboard.value, pos)
  const keys = [
    ...placed.furniture.map((o) => `furniture:${o.id}`),
    ...placed.walls.map((o) => `wall:${o.id}`),
    ...placed.lights.map((o) => `light:${o.id}`),
    ...placed.devices.map((o) => `device:${o.id}`),
    ...placed.rooms.map((o) => `room:${o.id}`),
  ]
  if (!keys.length) { toast('粘贴失败：没有可粘贴的对象'); return }
  clearSelection()
  if (keys.length === 1) syncSingleFromKey(keys[0])
  else multiKeys.value = keys
  toast(`已粘贴 ${keys.length} 个对象`)
}

// ================= 框选 / 多选操作 =================
function syncSingleFromKey(k) {
  const [t, id] = k.split(':')
  selectedId.value = ''; selectedFurnitureId.value = ''; selectedLightId.value = ''; selectedOpeningId.value = ''
  selectedWallId.value = ''; selectedRoomId.value = ''; selectedFloorId.value = ''
  if (t === 'device') selectedId.value = id
  else if (t === 'furniture') selectedFurnitureId.value = id
  else if (t === 'light') selectedLightId.value = id
  else if (t === 'opening') selectedOpeningId.value = id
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
  else { selectedId.value = ''; selectedWallId.value = ''; selectedRoomId.value = ''; selectedFurnitureId.value = ''; selectedLightId.value = ''; selectedFloorId.value = ''; selectedOpeningId.value = '' }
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
  if (keys.has(`floor:${floor.value.id}`)) {
    floor.value.floorPoly = null
    floor.value.floorEnabled = false
  }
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
    c.x = o.x + 28
    c.y = o.y + 28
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
    floor.value.lights.push(c); nk.push(`light:${c.id}`)
  }
  for (const w of floor.value.walls.filter((x) => keys.has(`wall:${x.id}`))) {
    const c = { id: uid('w'), pts: w.pts.map((p) => [p[0] + 28, p[1] + 28]), h: w.h, t: w.t }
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
function ctxCopy() { closeContextMenu(); copySelection() }
function ctxPaste() { closeContextMenu(); pasteClipboard() }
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

// 方向键微调选中对象（默认 1cm，Shift 10cm）；场景坐标不受画布尺寸限制
function nudgeSelection(dx, dy) {
  const f = floor.value
  // 多选：整组一起微调
  if (multiKeys.value.length >= 2) {
    pushHistory()
    translateKeys(multiKeys.value, dx, dy)
    return
  }
  let target = null
  if (selectedFurniture.value) target = { obj: selectedFurniture.value }
  else if (selectedLight.value) target = { obj: selectedLight.value }
  else if (selectedId.value) {
    const d = f.devices.find((x) => x.id === selectedId.value)
    if (d) target = { obj: d }
  } else if (selectedWall.value?.pts) target = { obj: selectedWall.value, ptsKey: 'pts' }
  else if (selectedRoom.value?.poly) target = { obj: selectedRoom.value, ptsKey: 'poly' }
  else if (selectedFloorId.value && f.floorPoly) target = { obj: f, ptsKey: 'floorPoly' }
  if (!target) return
  pushHistory()
  if (!target.ptsKey) {
    target.obj.x += dx
    target.obj.y += dy
    return
  }
  const pts = target.obj[target.ptsKey] || []
  target.obj[target.ptsKey] = pts.map((q) => [q[0] + dx, q[1] + dy])
}

// 按对象键集合整体平移（墙/房间/地板平移顶点，家具/灯光/设备平移坐标）
function translateKeys(keys, dx, dy) {
  const f = floor.value
  for (const k of keys) {
    const [t, id] = String(k).split(':')
    if (t === 'furniture') { const o = f.furniture.find((x) => x.id === id); if (o) { o.x += dx; o.y += dy } }
    else if (t === 'light') { const o = f.lights.find((x) => x.id === id); if (o) { o.x += dx; o.y += dy } }
    else if (t === 'device') { const o = f.devices.find((x) => x.id === id); if (o) { o.x += dx; o.y += dy } }
    else if (t === 'wall') { const o = f.walls.find((x) => x.id === id); if (o) o.pts = (o.pts || []).map((q) => [q[0] + dx, q[1] + dy]) }
    else if (t === 'room') { const o = f.rooms.find((x) => x.id === id); if (o) o.poly = (o.poly || []).map((q) => [q[0] + dx, q[1] + dy]) }
    else if (t === 'floor') { if (f.floorPoly) f.floorPoly = f.floorPoly.map((q) => [q[0] + dx, q[1] + dy]) }
  }
}

// 当前楼层所有几何的包围盒（居中计算用）
function floorBounds() {
  const f = floor.value
  const xs = [], ys = []
  const eat = (p) => { xs.push(p[0]); ys.push(p[1]) }
  for (const w of f.walls || []) for (const p of w.pts || []) eat(p)
  for (const r of f.rooms || []) for (const p of r.poly || []) eat(p)
  for (const p of f.floorPoly || []) eat(p)
  for (const o of f.furniture || []) { xs.push(o.x); ys.push(o.y) }
  for (const o of f.lights || []) { xs.push(o.x); ys.push(o.y) }
  for (const o of f.devices || []) { xs.push(o.x); ys.push(o.y) }
  if (!xs.length) return null
  return { minX: Math.min(...xs), maxX: Math.max(...xs), minY: Math.min(...ys), maxY: Math.max(...ys) }
}

// 模型方向：自定义旋转角度（正数顺时针，单位度）
const modelAngle = ref(0)

// 围绕模型包围盒中心旋转整层几何（墙/房间/地板/家具/灯光/设备），门窗随墙保持挂接
function rotateModel(deg) {
  const angle = Number(deg) || 0
  if (!angle) return
  const b = floorBounds()
  if (!b) { toast('当前楼层没有可旋转的对象'); return }
  const cx = (b.minX + b.maxX) / 2
  const cy = (b.minY + b.maxY) / 2
  const rad = (angle * Math.PI) / 180
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  const rot = (x, y) => {
    const dx = x - cx
    const dy = y - cy
    return [Math.round(cx + dx * cos - dy * sin), Math.round(cy + dx * sin + dy * cos)]
  }
  pushHistory()
  const f = floor.value
  for (const w of f.walls || []) w.pts = (w.pts || []).map((q) => rot(q[0], q[1]))
  for (const r of f.rooms || []) r.poly = (r.poly || []).map((q) => rot(q[0], q[1]))
  if (f.floorPoly) f.floorPoly = f.floorPoly.map((q) => rot(q[0], q[1]))
  for (const o of f.furniture || []) {
    const [x, y] = rot(o.x, o.y)
    o.x = x; o.y = y
    o.rotation = Math.round((((Number(o.rotation) || 0) + angle) % 360 + 360) % 360)
  }
  for (const o of f.lights || []) {
    const [x, y] = rot(o.x, o.y)
    o.x = x; o.y = y
    if (o.rotation != null) o.rotation = Math.round((((Number(o.rotation) || 0) + angle) % 360 + 360) % 360)
  }
  for (const o of f.devices || []) {
    const [x, y] = rot(o.x, o.y)
    o.x = x; o.y = y
  }
  toast(`模型已旋转 ${angle}°`)
}

// 把整层模型（墙/房间/地板/家具/灯光/设备）整体平移到画布正中
function centerModel() {
  const b = floorBounds()
  if (!b) { toast('当前楼层没有可居中的对象'); return }
  const dx = Math.round(doc.canvas.w / 2 - (b.minX + b.maxX) / 2)
  const dy = Math.round(doc.canvas.h / 2 - (b.minY + b.maxY) / 2)
  if (!dx && !dy) { toast('模型已在画布正中'); return }
  pushHistory()
  const f = floor.value
  for (const w of f.walls || []) w.pts = (w.pts || []).map((q) => [q[0] + dx, q[1] + dy])
  for (const r of f.rooms || []) r.poly = (r.poly || []).map((q) => [q[0] + dx, q[1] + dy])
  if (f.floorPoly) f.floorPoly = f.floorPoly.map((q) => [q[0] + dx, q[1] + dy])
  for (const o of f.furniture || []) { o.x += dx; o.y += dy }
  for (const o of f.lights || []) { o.x += dx; o.y += dy }
  for (const o of f.devices || []) { o.x += dx; o.y += dy }
  toast('模型已居中')
}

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
  if (isEditableTarget(e.target)) return    // 输入框内不触发单键快捷方式
  if (meta && (k === 'c' || k === 'C')) { e.preventDefault(); copySelection(); return }
  if (meta && (k === 'v' || k === 'V')) { e.preventDefault(); pasteClipboard(); return }
  if (k === 'Delete' || k === 'Backspace') { e.preventDefault(); deleteCurrentSelection() }
  else if (k === 'Escape') {
    if (contextMenu.value) { closeContextMenu(); return }
    if (tool.value) { setTool(''); return }    // 退出绘制/放置工具（草稿由 3D 画布自行清理）
    if (multiKeys.value.length) { multiKeys.value = []; return }
    clearSelection()
  }
  else if (k === 'q' || k === 'Q') {
    // C4D 式「选择工具」：退出当前工具并取消选择
    e.preventDefault()
    if (tool.value) setTool('')
    else clearSelection()
  }
  else if (k === 'f' || k === 'F') {
    e.preventDefault()
    focusSelection()
  }
  else if (k === 'g' || k === 'G') {
    // 网格吸附 + 网格显示一起开关
    e.preventDefault()
    snaps.value.grid = !snaps.value.grid
    toast(snaps.value.grid ? '网格吸附已开启' : '网格吸附已关闭')
  }
  else if (k === 'ArrowLeft' || k === 'ArrowRight' || k === 'ArrowUp' || k === 'ArrowDown') {
    e.preventDefault()
    const step = e.shiftKey ? 10 : 1
    const dx = k === 'ArrowLeft' ? -step : k === 'ArrowRight' ? step : 0
    const dy = k === 'ArrowUp' ? -step : k === 'ArrowDown' ? step : 0
    nudgeSelection(dx, dy)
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

// ---- 原生内嵌（?embed=1）：三件事 ----
// 1) 只留 3D 画面（楼层条/底栏/右侧栏/设备抽屉都交给原生）；
// 2) 每 80ms 把设备图标的屏幕位置回传给原生，原生浮标据此贴到模型上；
// 3) 设备点选/空白点选通过 JS 桥交给原生，弹原生面板。
const embedMode = typeof route !== 'undefined' && route.query && route.query.embed === '1'

let embedTimer = 0
let embedFitTimer = 0
let embedReadySent = false

function embedPost(anchors) {
  const host = window.FpNative
  if (!host) return
  try {
    host.anchors(JSON.stringify(anchors))
  } catch (e) { /* 宿主未注入时忽略 */ }
}

function pumpEmbed() {
  if (!embedMode) return
  const c = canvas3d.value
  if (c && c.projectDeviceAnchors) {
    embedPost({ stage: Math.round(c.holdWidth ? c.holdWidth() : 0), items: c.projectDeviceAnchors() })
    if (!embedReadySent) {
      embedReadySent = true
      try { window.FpNative && window.FpNative.ready() } catch (e) { /* ignore */ }
    }
  }
  embedTimer = window.setTimeout(pumpEmbed, 80)
}

onMounted(async () => {
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onGlobalKey)
  await loadDoc()
  await nextTick()
  syncDisplayHeight()
  if (store.ready && store.activeID > 0) loadRegistry()
  // 实例切换 → 注册表变化，重新拉取（文档为用户级，不随实例变）
  stopWatch = watch(() => store.activeID, (id) => { if (id > 0) loadRegistry(true) })

  if (embedMode) {
    document.documentElement.classList.add('fp-embed-native')
    // 原生面板叠在舞台之上，WebView 自身尺寸全程不变，所以这里用原生回传的
    // 「可视带」像素高度撑起 main（见 main.css 的 position:absolute），
    // 面板折叠时页面高度连续变化，画布跟着逐帧同步，但不会被 WebView 拉伸。
    let embedPlanState = false
    let embedRefitTimer = 0
    const fitEmbedStage = (w, h) => {
      if (!w || !h) return
      const pxH = `${Math.round(h)}px`
      const mainEl = document.querySelector('main')
      if (mainEl) {
        mainEl.style.height = pxH
        mainEl.style.width = `${Math.round(w)}px`
      }
      const appEl = document.getElementById('app')
      if (appEl) appEl.style.height = pxH
      // 视图根链上可能残留 100dvh（= WebView 高度），会让画布比可视带高、下半截被原生面板盖住
      let el = document.querySelector('canvas')?.parentElement
      while (el && el !== appEl && el !== mainEl) {
        el.style.height = '100%'
        el.style.minHeight = '0'
        el.style.maxHeight = '100%'
        el = el.parentElement
      }
    }
    // 原生端可视带尺寸变化（首次布局 / 面板展开收起都会触发，收起动画期间约每 24ms 一次）。
    // 页面高度立即跟随（画布逐帧重排），相机也逐帧贴到当前尺寸的取景 ——
    // 这样模型在整段动画里既不会被拉伸，也不会先变大再回缩「抖一下」。
    let embedStageW = 0
    let embedStageH = 0
    window.__fpSetStage = (w, h) => {
      if (!w || !h) return
      // 同尺寸重复推送直接忽略（原生在页面加载后会补推几次做兜底）
      if (w === embedStageW && h === embedStageH) return
      embedStageW = w
      embedStageH = h
      fitEmbedStage(w, h)
      if (canvas3d.value && canvas3d.value.fitNow) canvas3d.value.fitNow()
    }
    // 窄竖屏舞台：相机稍微拉近，模型更饱满
    if (canvas3d.value && canvas3d.value.setFitScale) canvas3d.value.setFitScale(0.95)
    // 首帧容器尺寸可能还没稳定，稍后再平滑取景一次
    window.setTimeout(() => {
      if (canvas3d.value && canvas3d.value.setPlanMode) canvas3d.value.setPlanMode(embedPlanState)
    }, 500)
    window.__fpEmbed = {
      // 原生主题同步：页面底色 + 3D 舞台底色 + 深浅类，保证 WebView 与原生壳一体
      setTheme: (hex, dark) => {
        const c = /^#[0-9a-f]{6}$/i.test(hex || '') ? hex : ''
        document.documentElement.classList.toggle('dark', Boolean(dark))
        const apply = (el) => {
          if (!el) return
          el.style.background = c
        }
        apply(document.documentElement)
        apply(document.body)
        const app = document.getElementById('app')
        if (app) {
          apply(app)
          apply(app.firstElementChild)
        }
        document.querySelectorAll('main').forEach(apply)
        if (canvas3d.value && canvas3d.value.setSceneBg) canvas3d.value.setSceneBg(c)
      },
      reset: () => { embedPlanState = false; return canvas3d.value && canvas3d.value.setPlanMode(false) },
      plan: (on) => { embedPlanState = Boolean(on); return canvas3d.value && canvas3d.value.setPlanMode(Boolean(on)) },
      focus: (id) => canvas3d.value && canvas3d.value.focusDevice(id),
      // 房间聚焦：把镜头挪到房间多边形重心（原生点房间卡时调用）
      room: (id) => {
        const r = (floor.value.rooms || []).find((x) => x.id === id)
        if (!r || !r.poly || r.poly.length < 3 || !canvas3d.value) return
        let sx = 0
        let sy = 0
        for (const p of r.poly) { sx += p[0]; sy += p[1] }
        canvas3d.value.focusOn(sx / r.poly.length, sy / r.poly.length)
      },
      floor: (i) => { floorIdx.value = Number(i) || 0 },
      reload: () => { loadDoc() },
    }
    pumpEmbed()
  }
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onGlobalKey)
  window.removeEventListener('pointermove', onPaletteMove)
  window.removeEventListener('pointermove', onFurniturePaletteMove)
  if (saveTimer) clearTimeout(saveTimer)
  if (stopWatch) stopWatch()
  if (embedTimer) window.clearTimeout(embedTimer)
  if (embedMode) {
    document.documentElement.classList.remove('fp-embed-native')
    delete window.__fpSetStage
    delete window.__fpEmbed
  }
})
</script>

