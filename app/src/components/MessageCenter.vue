<template>
  <Teleport to="body">
    <Transition name="drawer-sheet">
      <!-- 根层 fixed inset-0 但无背景：只是点击捕获层（点浮窗外即关闭），不遮蔽页面。
           用 pointerdown 而非 click：移动端点击底栏打开时，touchend 后会补发一次 click，
           此时浮层已插入 DOM，click 会命中遮罩并立刻关闭，表现为「点了没反应」。
           pointerdown 在浮层插入前已派发完，可避免这一帧误关。 -->
      <div v-if="imOpen" class="fixed inset-0 z-[80]" @pointerdown.self="closeIm">
        <!-- 气泡浮窗：
             手机端——底部浮层，四周留边距（app 仍可见，非全屏覆盖）；
             桌面端——右上角头像下方弹出的聊天窗，固定 24rem 宽 -->
        <div class="im-card-in drawer-sheet-panel absolute flex flex-col overflow-hidden bg-surface border border-border rounded-t-2xl rounded-b-none shadow-2xl
                       left-0 right-0 bottom-0 top-auto h-[78dvh]
                       sm:left-auto sm:right-4 sm:bottom-auto sm:top-[4.5rem] sm:w-[24rem] sm:h-[min(36rem,calc(100vh-6rem))] sm:rounded-2xl"
          :style="apkLandscape ? {
            right: 'calc(80px + var(--sai-right))',
            top: 'calc(12px + var(--sai-top))',
            bottom: 'calc(12px + var(--sai-bottom))',
            height: 'auto',
            width: '25rem',
          } : null"
          @click.stop>
          <!-- 会话列表面板 -->
          <div :class="['flex-1 min-h-0 flex-col bg-surface-alt/60', listVisible ? 'flex' : 'hidden']">
            <div class="flex items-center justify-between px-4 py-3 border-b border-border">
              <h2 class="font-headline text-on-background font-semibold text-base">{{ isApk ? '消息与通知' : '消息与共享' }}</h2>
              <button @click="closeIm" title="关闭" class="w-10 h-10 rounded-full hover:bg-surface flex items-center justify-center text-muted hover:text-on-surface transition-colors">
                <span class="material-symbols-outlined">close</span>
              </button>
            </div>

            <!-- 新建会话 / 共享目标 -->
            <div class="px-3 pt-2">
              <button @click="togglePicker"
                class="w-full flex items-center gap-2 px-3 py-2 rounded-xl bg-primary text-on-primary text-sm font-medium hover:bg-primary-hover transition-colors">
                <span class="material-symbols-outlined text-base">add_comment</span> 发起会话 / 共享
              </button>
              <div v-if="showPicker" class="mt-2 max-h-56 overflow-y-auto rounded-xl bg-background border border-border p-1">
                <button v-for="u in candidates" :key="u"
                  @click="startChat(u)"
                  class="w-full flex items-center gap-2 px-3 py-2 rounded-lg hover:bg-surface-hover text-sm text-on-surface transition-colors text-left">
                  <span class="w-6 h-6 rounded-full overflow-hidden shrink-0 flex items-center justify-center bg-surface-alt border border-border">
                    <img v-if="avatarForUser(u)" :src="avatarForUser(u)" alt="" class="w-full h-full object-cover">
                    <span v-else class="material-symbols-outlined text-accent text-base">account_circle</span>
                  </span> {{ u }}
                </button>
                <p v-if="!candidates.length" class="px-3 py-2 text-xs text-muted font-body">没有可聊天的用户</p>
              </div>
            </div>

            <!-- 会话列表 -->
            <div class="flex-1 overflow-y-auto py-2">
              <button v-for="c in convList" :key="c.user"
                @click="openConv(c.user)"
                class="w-full flex items-center gap-3 px-4 py-3 hover:bg-surface-hover/70 transition-colors text-left border-b border-border/50"
                :class="activeUser === c.user ? 'bg-surface-hover/70' : ''">
                <span v-if="c.user === ASSISTANT" class="material-symbols-outlined text-xl shrink-0 text-primary">smart_toy</span>
                <span v-else-if="c.user === NOTIFY" class="material-symbols-outlined text-xl shrink-0 text-primary">notifications</span>
                <span v-else class="w-9 h-9 rounded-full overflow-hidden shrink-0 flex items-center justify-center bg-surface-alt border border-border">
                  <img v-if="avatarForUser(c.user)" :src="avatarForUser(c.user)" alt="" class="w-full h-full object-cover">
                  <span v-else class="material-symbols-outlined text-accent text-xl">account_circle</span>
                </span>
                <div class="flex-1 min-w-0">
                  <div class="flex items-center justify-between">
                    <p class="text-on-surface text-sm font-medium truncate">{{ displayName(c.user) }}</p>
                    <span v-if="c.pending && c.pending > 0" class="ml-2 px-1.5 py-0.5 rounded-full bg-error/15 text-error text-[10px] font-semibold shrink-0">共享{{ c.pending > 9 ? '9+' : c.pending }}</span>
                  </div>
                  <p class="text-muted text-xs truncate font-body">{{ lastPreview(c) }}</p>
                </div>
                <div class="flex flex-col items-end gap-0.5 shrink-0">
                  <span class="text-muted text-[10px] font-body">{{ fmtTime(c.last?.created_at) }}</span>
                  <span v-if="c.unread > 0" class="w-5 h-5 rounded-full bg-error text-white text-[10px] font-bold flex items-center justify-center">{{ c.unread > 9 ? '9+' : c.unread }}</span>
                </div>
              </button>
              <p v-if="!conversations.length" class="px-4 py-6 text-muted text-xs text-center font-body">暂无会话</p>
            </div>
          </div>

          <!-- 消息线程 -->
          <div :class="['flex-1 min-h-0 flex-col min-w-0', threadVisible ? 'flex' : 'hidden']">
            <!-- 系统通知：作为普通会话展示，不再单独分 Tab -->
            <template v-if="isNotifyThread">
              <div class="flex items-center gap-2 px-4 py-3 border-b border-border">
                <button @click="backToList" title="返回会话列表" class="w-10 h-10 rounded-full -ml-1 hover:bg-surface-hover flex items-center justify-center text-muted hover:text-on-surface transition-colors shrink-0">
                  <span class="material-symbols-outlined">arrow_back</span>
                </button>
                <span class="material-symbols-outlined text-lg text-primary">notifications</span>
                <h3 class="text-on-background font-semibold text-sm truncate flex-1">系统通知</h3>
                <button v-if="notes.length" @click="readAllNotices" class="text-xs text-primary font-medium shrink-0">全部已读</button>
              </div>
              <div class="flex-1 overflow-y-auto px-4 py-3 space-y-2 bg-background/40">
                <div v-for="n in notes" :key="n.entity_id" class="rounded-xl border border-border bg-surface-alt p-3">
                  <div class="flex items-start gap-2">
                    <span class="material-symbols-outlined text-primary text-lg shrink-0">campaign</span>
                    <div class="flex-1 min-w-0">
                      <p class="text-sm font-medium text-on-surface break-words">{{ titleOf(n) }}</p>
                      <p class="mt-0.5 text-xs text-muted whitespace-pre-wrap break-words">{{ messageOf(n) }}</p>
                      <p class="mt-1 text-[10px] text-muted font-body">{{ timeOf(n) }}</p>
                    </div>
                    <button @click="dismissNotice(n)" title="清除通知" class="w-7 h-7 rounded-full hover:bg-surface flex items-center justify-center text-muted hover:text-on-surface transition-colors shrink-0">
                      <span class="material-symbols-outlined text-sm">close</span>
                    </button>
                  </div>
                </div>
                <div v-if="!notes.length" class="flex flex-col items-center py-10 text-center">
                  <span class="material-symbols-outlined text-4xl text-muted opacity-40 mb-2">notifications_off</span>
                  <p class="text-xs text-muted font-body">暂无系统通知</p>
                </div>
              </div>
            </template>

            <template v-else-if="activeUser">
              <div class="flex items-center gap-2 px-4 py-3 border-b border-border">
                <button @click="backToList" title="返回会话列表" class="w-10 h-10 rounded-full -ml-1 hover:bg-surface-hover flex items-center justify-center text-muted hover:text-on-surface transition-colors shrink-0">
                  <span class="material-symbols-outlined">arrow_back</span>
                </button>
                <span v-if="isAssistant" class="material-symbols-outlined text-lg text-primary">smart_toy</span>
                <span v-else class="w-7 h-7 rounded-full overflow-hidden shrink-0 flex items-center justify-center bg-surface-alt border border-border">
                  <img v-if="avatarForUser(activeUser)" :src="avatarForUser(activeUser)" alt="" class="w-full h-full object-cover">
                  <span v-else class="material-symbols-outlined text-accent text-lg">account_circle</span>
                </span>
                <h3 class="text-on-background font-semibold text-sm truncate">{{ displayName(activeUser) }}</h3>
                <!-- TTS 朗读引擎快选（仅智家助手）：读写当前运行环境对应的偏好键，与设置页格式一致 -->
                <UiSelect v-if="isAssistant" v-model="ttsSel" @change="saveTTS" @click.stop
                  title="朗读引擎：智家助手回复用哪种声音朗读"
                  class="ml-auto max-w-[42%] shrink-0"
                  :options="ttsOptions" />
                <!-- 对话代理选择（仅智家助手）：内置代理只能控制设备，LLM 代理才能闲聊问答 -->
                <UiSelect v-if="isAssistant && haAgents.length" v-model="haAgentSel" @change="saveHaAgent" @click.stop
                  title="对话代理：决定智家助手如何思考与回答"
                  class="max-w-[42%] shrink-0"
                  :options="haAgentOptions" />
              </div>

              <div ref="listEl" class="flex-1 overflow-y-auto px-4 py-3 space-y-3 bg-background/40">
                <!-- 向上加载更早消息（游标分页） -->
                <div v-if="hasMore" class="text-center pb-1">
                  <button @click="loadOlder" :disabled="loadingOlder"
                    class="px-3 py-1 rounded-full border border-border text-muted hover:text-primary hover:border-primary/40 text-xs transition-colors disabled:opacity-60">
                    {{ loadingOlder ? '加载中…' : '加载更早消息' }}
                  </button>
                </div>
                <template v-for="m in messages" :key="m.id">
                  <!-- 撤回占位 -->
                  <div v-if="m.status === 'recalled'" class="flex" :class="m.from === auth.user ? 'justify-end' : 'justify-start'">
                    <p class="px-3 py-1 rounded-full bg-surface-alt border border-border text-muted text-xs italic font-body">
                      {{ m.from === auth.user ? '你撤回了一条消息' : `${m.from} 撤回了一条消息` }}
                    </p>
                  </div>
                  <div v-else class="flex group items-end gap-2" :class="m.from === auth.user ? 'justify-end' : 'justify-start'">
                  <!-- 对方（含助手）头像：用户自定义头像优先，未设置回退默认图标 -->
                  <span v-if="m.from !== auth.user" class="shrink-0 w-7 h-7 rounded-full overflow-hidden bg-surface-alt border border-border flex items-center justify-center">
                    <img v-if="avatarForUser(m.from)" :src="avatarForUser(m.from)" alt="" class="w-full h-full object-cover">
                    <span v-else class="material-symbols-outlined text-base" :class="m.from === ASSISTANT ? 'text-primary' : 'text-accent'">{{ m.from === ASSISTANT ? 'smart_toy' : 'account_circle' }}</span>
                  </span>
                  <!-- 共享卡片 -->
                  <div v-if="m.type === 'share'" class="max-w-[85%] sm:max-w-[300px] w-full">
                    <div class="rounded-xl border border-border bg-surface-alt p-3 shadow-sm">
                      <p class="text-on-surface text-sm font-semibold flex items-center gap-1.5">
                        <span class="material-symbols-outlined text-primary text-base">dashboard</span> 仪表盘共享
                      </p>
                      <p class="mt-1 text-muted text-xs font-body">{{ shareStatus(m) }}</p>
                      <p class="mt-0.5 text-muted text-[11px] font-body flex items-center gap-1">
                        <span class="material-symbols-outlined text-xs shrink-0">devices</span>目标：{{ targetsLabel(m.targets) }}
                      </p>
                      <div v-if="showActions(m)" class="mt-2 flex gap-2">
                        <button @click="doAccept(m)" class="flex-1 py-1.5 rounded-lg bg-primary hover:bg-primary-hover text-on-primary text-xs font-semibold transition-colors">接受</button>
                        <button @click="doDecline(m)" class="flex-1 py-1.5 rounded-lg border border-border text-muted hover:text-error hover:border-error/40 text-xs transition-colors">拒绝</button>
                      </div>
                      <p v-if="m.status && !showActions(m)" class="mt-1.5 text-xs font-body" :class="m.status === 'accepted' ? 'text-success' : m.status === 'declined' ? 'text-muted' : 'text-accent'">
                        {{ m.status === 'accepted' ? '已接受' : m.status === 'declined' ? '已拒绝' : '待处理' }}
                      </p>
                    </div>
                    <p class="mt-1 px-1 text-muted text-[10px] font-body">{{ fmtTime(m.created_at) }}</p>
                  </div>

                  <!-- 设备卡片 -->
                  <div v-else-if="m.type === 'device'" class="max-w-[85%] sm:max-w-[300px] w-full">
                    <div class="rounded-xl border border-border bg-surface-alt p-3 shadow-sm"
                      :class="deviceAvailable(m) ? 'border-primary/30' : ''">
                      <div class="flex items-start gap-3">
                        <div class="w-10 h-10 rounded-xl bg-surface flex items-center justify-center border border-border shrink-0"
                          :class="{ 'bg-primary/15 border-primary/30': deviceAvailable(m) }">
                          <span class="material-symbols-outlined text-lg text-muted"
                            :class="{ 'text-primary': deviceAvailable(m), 'text-success': deviceBusyState(m) === 'on' }">
                            {{ deviceIcon(m) }}
                          </span>
                        </div>
                        <div class="min-w-0 flex-1">
                          <p class="text-on-surface text-sm font-semibold truncate">{{ deviceName(m) }}</p>
                          <p class="text-muted text-[11px] font-body truncate">{{ deviceEntityID(m) }}</p>
                          <p class="mt-1 text-xs font-body" :class="deviceStateTone(m)">{{ deviceStateText(m) }}</p>
                        </div>
                      </div>
                      <div class="mt-2.5 flex items-center gap-2">
                        <button v-if="deviceAvailable(m) && deviceTogglable(m)"
                          @click="deviceToggle(m)"
                          class="flex-1 flex items-center justify-center gap-1.5 py-1.5 rounded-lg text-xs font-semibold transition-colors"
                          :class="deviceBusyState(m) === 'on'
                            ? 'bg-primary/15 text-on-primary hover:bg-primary/25'
                            : 'bg-primary hover:bg-primary-hover text-on-primary'">
                          <span class="material-symbols-outlined text-sm">{{ deviceBusyState(m) === 'on' ? 'toggle_on' : 'toggle_off' }}</span>
                          {{ deviceBusyState(m) === 'on' ? '已开启 · 点按关闭' : '关闭 · 点按开启' }}
                        </button>
                        <span v-else class="flex-1 text-center text-[11px] text-muted font-body py-1.5">匹配不到该设备</span>
                        <span v-if="debrief" class="text-success inline-flex items-center gap-0.5 text-[10px] font-body"><span class="material-symbols-outlined text-xs">done</span></span>
                      </div>
                    </div>
                    <p class="mt-1 px-1 text-muted text-[10px] font-body">{{ fmtTime(m.created_at) }}</p>
                  </div>

                  <!-- 图片消息 -->
                  <div v-else-if="m.type === 'image'" class="max-w-[85%] sm:max-w-[300px]">
                    <img :src="authMediaUrl(m.image?.url)" :alt="m.image?.name || '图片'" loading="lazy"
                      @click="lightbox = authMediaUrl(m.image?.url)"
                      class="block max-h-64 w-auto rounded-2xl cursor-zoom-in border border-border shadow-sm bg-surface-alt"
                      :class="m.from === auth.user ? 'rounded-br-sm' : 'rounded-bl-sm'">
                    <p class="mt-1 px-1 text-muted text-[10px] font-body flex items-center gap-1" :class="m.from === auth.user ? 'justify-end' : ''">
                      {{ fmtTime(m.created_at) }}
                      <span v-if="m.from === auth.user" :class="m.read ? 'text-primary' : ''">{{ m.read ? '· 已读' : '· 已送达' }}</span>
                    </p>
                  </div>

                  <!-- 语音消息 -->
                  <div v-else-if="m.type === 'audio'" class="max-w-[85%]">
                    <div class="flex items-center gap-2 pl-3 pr-3.5 py-2 rounded-2xl cursor-pointer active:opacity-80 transition-opacity"
                      :class="m.from === auth.user ? 'bg-primary text-on-primary rounded-br-sm' : 'bg-surface-alt border border-border text-on-surface rounded-bl-sm'"
                      @click="playAudio(m)">
                      <span class="material-symbols-outlined text-xl shrink-0">{{ playingId === m.id ? 'graphic_eq' : 'play_arrow' }}</span>
                      <div class="flex items-center gap-[2px] h-5">
                        <span v-for="i in 12" :key="i" class="w-[2px] rounded-full"
                          :class="m.from === auth.user ? 'bg-on-primary/80' : 'bg-primary/70'"
                          :style="{ height: waveBar(m, i) + 'px' }"></span>
                      </div>
                      <span class="text-xs tabular-nums shrink-0">{{ m.audio?.duration || 0 }}″</span>
                    </div>
                    <p class="mt-1 px-1 text-muted text-[10px] font-body flex items-center gap-1" :class="m.from === auth.user ? 'justify-end' : ''">
                      {{ fmtTime(m.created_at) }}
                      <span v-if="m.from === auth.user" :class="m.read ? 'text-primary' : ''">{{ m.read ? '· 已读' : '· 已送达' }}</span>
                    </p>
                  </div>

                  <!-- 文本气泡（含表情） -->
                  <div v-else class="max-w-[85%]">
                    <div class="px-3.5 py-2 rounded-2xl text-sm leading-relaxed whitespace-pre-wrap break-words relative"
                      :class="m.from === auth.user ? 'bg-primary text-on-primary rounded-br-sm' : 'bg-surface-alt border border-border text-on-surface rounded-bl-sm'">
                      <template v-for="(s, i) in segOf(m.content).segs" :key="i"><span v-if="s.t === 'e'" :class="segOf(m.content).big ? 'text-[1.6rem] leading-7 mx-px' : ''">{{ s.v }}</span><template v-else>{{ s.v }}</template></template>
                      <button v-if="m.from === ASSISTANT" @click="speakMessage(m)" :title="ttsPlayingId === m.id ? '停止朗读' : '语音朗读'"
                        class="ml-2 align-middle inline-flex items-center justify-center w-6 h-6 rounded-full transition-colors"
                        :class="ttsPlayingId === m.id ? 'text-primary' : 'text-muted hover:text-primary'">
                        <span class="material-symbols-outlined text-base">{{ ttsPlayingId === m.id ? 'stop' : 'volume_up' }}</span>
                      </button>
                    </div>
                    <p class="mt-1 px-1 text-muted text-[10px] font-body flex items-center gap-1" :class="m.from === auth.user ? 'justify-end' : ''">
                      {{ fmtTime(m.created_at) }}
                      <span v-if="m.from === auth.user && m.to !== ASSISTANT" :class="m.read ? 'text-primary' : ''">{{ m.read ? '· 已读' : '· 已送达' }}</span>
                    </p>
                  </div>

                  <!-- 撤回按钮（自己的文本/图片/语音消息，悬停行内显示；本地回显的临时消息 id<0 不可撤回） -->
                  <button v-if="m.id > 0 && m.from === auth.user && (m.type === 'text' || m.type === 'image' || m.type === 'audio')" @click="doRecall(m)" title="撤回"
                    class="self-center w-7 h-7 rounded-full text-muted hover:text-error hover:bg-error/10 opacity-0 group-hover:opacity-100 focus:opacity-100 transition-all shrink-0">
                    <span class="material-symbols-outlined text-sm">undo</span>
                  </button>
                  <!-- 自己的头像 -->
                  <span v-if="m.from === auth.user" class="shrink-0 w-7 h-7 rounded-full overflow-hidden bg-primary/15 border border-primary/30 flex items-center justify-center">
                    <img v-if="auth.avatar" :src="auth.avatar" alt="" class="w-full h-full object-cover">
                    <span v-else class="material-symbols-outlined text-primary text-base">person</span>
                  </span>
                  </div>
                </template>
                <p v-if="!messages.length" class="text-muted text-center text-xs py-8 font-body">{{ isAssistant ? '向智家助手提问，如：打开客厅灯、今天天气怎样' : '没有消息，打个招呼吧' }}</p>
                <!-- 思考中指示：助手会话等待 LLM 回复期间显示，避免误以为卡死 -->
                <div v-if="busy && isAssistant" class="flex justify-start">
                  <div class="px-4 py-2.5 rounded-2xl rounded-bl-sm bg-surface-alt border border-border flex items-center gap-1.5">
                    <span v-for="i in 3" :key="i" class="w-1.5 h-1.5 rounded-full bg-muted animate-co-bounce" :style="{ animationDelay: (i - 1) * 0.15 + 's' }"></span>
                  </div>
                </div>
              </div>

              <!-- 输入区 -->
              <div class="border-t border-border px-4 py-3 bg-surface">
                <!-- 表情面板（微信风格：分类网格 + 底部标签栏） -->
                <Transition name="im-pop">
                  <div v-if="showEmoji" class="mb-2 rounded-xl border border-border bg-background shadow-lg overflow-hidden flex flex-col" style="height:240px">
                    <div class="flex-1 overflow-y-auto p-2">
                      <p v-if="emojiCat === 'recent' && !recentEmojis.length" class="text-center text-xs text-muted py-10 font-body">暂无最近使用的表情</p>
                      <div v-else class="grid grid-cols-7 sm:grid-cols-9 gap-0.5">
                        <button v-for="(e, i) in panelEmojis" :key="i"
                          @mousedown.prevent @click="insertEmoji(e)"
                          class="w-9 h-9 rounded-lg hover:bg-surface-hover text-xl leading-none transition-colors flex items-center justify-center">{{ e }}</button>
                      </div>
                    </div>
                    <!-- 底部分类栏 -->
                    <div class="border-t border-border bg-surface-alt flex items-center gap-0.5 px-1 py-1 shrink-0">
                      <button v-for="t in EMOJI_TABS" :key="t.key" @click="emojiCat = t.key"
                        class="w-8 h-8 rounded-md flex items-center justify-center transition-colors"
                        :class="emojiCat === t.key ? 'bg-primary/15' : 'hover:bg-surface-hover'">
                        <span v-if="t.icon" class="material-symbols-outlined text-lg"
                          :class="emojiCat === t.key ? 'text-primary' : 'text-muted'">{{ t.icon }}</span>
                        <span v-else class="text-base leading-none">{{ t.glyph }}</span>
                      </button>
                      <div class="flex-1"></div>
                      <button @mousedown.prevent @click="backspaceEmoji" title="删除"
                        class="w-9 h-8 rounded-md hover:bg-surface-hover flex items-center justify-center text-muted transition-colors">
                        <span class="material-symbols-outlined text-lg">backspace</span>
                      </button>
                    </div>
                  </div>
                </Transition>
                <!-- 设备选择面板 -->
                <Transition name="im-pop">
                  <div v-if="showDevicePicker" class="mb-2 rounded-xl border border-border bg-background p-2 shadow-lg max-h-52 overflow-y-auto">
                    <div class="flex items-center gap-2 mb-1.5 px-1">
                      <span class="text-[10px] uppercase tracking-wide text-muted font-semibold font-body flex-1">发送设备（当前实例实体，对方按 entity_id 匹配后可直接控制）</span>
                      <button @click="reloadDevices" class="text-muted hover:text-primary transition-colors"><span class="material-symbols-outlined text-sm">refresh</span></button>
                    </div>
                    <p v-if="!deviceCandidates.length" class="px-2 py-3 text-center text-muted text-xs font-body">暂无实体，或尚未配置 HA token</p>
                    <div v-for="d in deviceCandidates" :key="d.entity_id" class="flex items-center gap-2 px-2 py-1.5 rounded-lg hover:bg-surface-hover transition-colors cursor-pointer" @click="sendDeviceCard(d)">
                      <span class="material-symbols-outlined text-base text-accent shrink-0">{{ domainIcon(d.domain) }}</span>
                      <span class="text-sm text-on-surface truncate flex-1">{{ d.friendly_name || d.entity_id }}</span>
                      <span class="text-muted text-[10px] font-body shrink-0">{{ d.domain }}</span>
                    </div>
                  </div>
                </Transition>

                <!-- 隐藏文件选择：相册 / 拍摄 -->
                <input ref="imgInput" type="file" accept="image/jpeg,image/png,image/gif,image/webp" class="hidden" @change="onPickImage">
                <input ref="camInput" type="file" accept="image/*" capture="environment" class="hidden" @change="onPickImage">

                <!-- 多人通话选择面板 -->
                <Transition name="im-pop">
                  <div v-if="showGroupPicker" class="mb-2 rounded-xl border border-border bg-background p-2 shadow-lg max-h-60 overflow-y-auto">
                    <div class="flex items-center justify-between mb-1.5 px-1">
                      <span class="text-[10px] uppercase tracking-wide text-muted font-semibold font-body">选择群聊成员</span>
                      <button @click="startGroupCall"
                        class="px-3 py-1 rounded-full bg-primary text-on-primary text-xs font-semibold">发起 ({{ groupCount }})</button>
                    </div>
                    <button v-for="u in candidates" :key="u" @click="toggleGroupUser(u)"
                      class="w-full flex items-center gap-2 px-2 py-2 rounded-lg hover:bg-surface-hover text-sm text-on-surface transition-colors text-left">
                      <span class="w-5 h-5 rounded-md border flex items-center justify-center text-[10px]"
                        :class="groupSel[u] ? 'bg-primary border-primary text-on-primary' : 'border-border text-transparent'">check</span>
                      <span class="w-6 h-6 rounded-full overflow-hidden shrink-0 flex items-center justify-center bg-surface-alt border border-border">
                        <img v-if="avatarForUser(u)" :src="avatarForUser(u)" alt="" class="w-full h-full object-cover">
                        <span v-else class="material-symbols-outlined text-accent text-base">account_circle</span>
                      </span> {{ u }}
                    </button>
                  </div>
                </Transition>

                <!-- 仪表盘共享面板：选择目标端（接受后仅覆盖对方对应端排版，另端不受影响） -->
                <Transition name="im-pop">
                  <div v-if="showSharePanel" class="mb-2 rounded-xl border border-border bg-background p-3 shadow-lg">
                    <div class="flex items-center justify-between mb-2 px-1">
                      <span class="text-[10px] uppercase tracking-wide text-muted font-semibold font-body">共享仪表盘 · {{ shareCardCount }} 张卡片</span>
                      <button @click="showSharePanel = false" class="text-muted hover:text-on-surface transition-colors" title="取消共享">
                        <span class="material-symbols-outlined text-sm">close</span>
                      </button>
                    </div>
                    <p class="px-1 mb-1.5 text-xs text-muted font-body">选择要覆盖对方哪一端的仪表盘，未选中的端保持不变</p>
                    <div class="flex gap-2 px-1">
                      <button v-for="(label, key) in shareTargetLabels" :key="key" @click="shareSel[key] = !shareSel[key]"
                        class="flex-1 flex items-center justify-center gap-1.5 px-2 py-2 rounded-lg border text-sm transition-colors"
                        :class="shareSel[key] ? 'bg-primary/10 border-primary/50 text-primary font-semibold' : 'bg-surface border-border text-muted hover:text-on-surface'">
                        <span class="material-symbols-outlined text-base">{{ key === 'web' ? 'desktop_windows' : 'smartphone' }}</span>{{ label }}
                        <span v-if="shareSel[key]" class="material-symbols-outlined text-base">check_circle</span>
                      </button>
                    </div>
                    <button @click="confirmShare" :disabled="busy"
                      class="mt-2.5 w-full py-2 rounded-lg bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors disabled:opacity-50">
                      发送共享
                    </button>
                  </div>
                </Transition>

                <!-- 加号功能面板（微信式网格） -->
                <Transition name="im-pop">
                  <div v-if="showPlus" class="mb-2 grid grid-cols-4 gap-x-2 gap-y-3 rounded-xl border border-border bg-background p-3 shadow-lg">
                    <button @click="triggerCamera" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-accent">photo_camera</span></span>
                      <span class="text-[10px] text-muted font-body">拍摄</span>
                    </button>
                    <button @click="pickImage" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-accent">image</span></span>
                      <span class="text-[10px] text-muted font-body">相册</span>
                    </button>
                    <button @click="openDevicePicker" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-accent">devices_other</span></span>
                      <span class="text-[10px] text-muted font-body">设备</span>
                    </button>
                    <button @click="share" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-accent">share</span></span>
                      <span class="text-[10px] text-muted font-body">共享</span>
                    </button>
                    <button @click="beginOneCall" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-success">call</span></span>
                      <span class="text-[10px] text-muted font-body">语音通话</span>
                    </button>
                    <button @click="openGroupPicker" class="im-plus-item flex flex-col items-center gap-1">
                      <span class="w-11 h-11 rounded-xl bg-surface flex items-center justify-center shadow-sm"><span class="material-symbols-outlined text-success">groups</span></span>
                      <span class="text-[10px] text-muted font-body">语音群聊</span>
                    </button>
                  </div>
                </Transition>

                <!-- 输入行 -->
                <div class="flex items-center gap-2">
                  <button @click="toggleVoiceMode" :title="voiceMode ? '切换键盘' : '切换语音'"
                    class="w-10 h-10 shrink-0 rounded-full text-muted hover:text-primary hover:bg-primary/10 flex items-center justify-center transition-colors">
                    <span class="material-symbols-outlined text-xl">{{ voiceMode ? 'keyboard' : 'mic' }}</span>
                  </button>

                  <input v-if="!voiceMode" ref="composeInput" v-model="compose" @keyup.enter="send" :placeholder="isAssistant ? '问助手：天气、设备、闲聊…' : '输入消息…'"
                    :disabled="busy" @focus="closePanels"
                    class="flex-1 min-w-0 bg-background border border-border rounded-xl px-3 py-2 text-sm text-on-surface placeholder:text-muted focus:border-primary focus:outline-none transition-colors">

                  <button v-else
                    class="flex-1 min-w-0 rounded-xl border border-border bg-background px-3 py-2 text-sm font-semibold text-on-surface active:bg-surface-hover transition-colors"
                    @touchstart.prevent="recStart" @touchend.prevent="recEnd" @touchmove.prevent="recMove" @touchcancel.prevent="recCancelOnly"
                    @mousedown="recStart" @mouseup="recEnd" @mouseleave="recEndIfActive">
                    按住&nbsp;说话
                  </button>

                  <button @click="toggleEmoji" @mousedown.prevent :disabled="busy" title="表情"
                    class="w-10 h-10 shrink-0 rounded-full flex items-center justify-center transition-colors"
                    :class="showEmoji ? 'text-primary bg-primary/10' : 'text-muted hover:text-primary'">
                    <span class="material-symbols-outlined text-xl">mood</span>
                  </button>

                  <button v-if="!voiceMode && compose.trim()" @click="send"
                    class="shrink-0 px-3.5 py-2 rounded-xl bg-primary hover:bg-primary-hover text-on-primary text-sm font-semibold transition-colors">发送</button>
                  <button v-else-if="!isAssistant" @click="togglePlus" :disabled="busy" title="更多功能"
                    class="w-10 h-10 shrink-0 rounded-full flex items-center justify-center transition-colors"
                    :class="showPlus ? 'text-primary bg-primary/10' : 'text-muted hover:text-primary'">
                    <span class="material-symbols-outlined text-xl">add</span>
                  </button>
                </div>

                <!-- 录音中提示（浮窗内居中，微信式） -->
                <div v-if="recUI" class="absolute inset-0 z-50 flex items-center justify-center pointer-events-none">
                  <div class="rounded-2xl bg-black/75 px-6 py-5 flex flex-col items-center min-w-[8.5rem]">
                    <span class="material-symbols-outlined text-5xl" :class="recCancel ? 'text-error' : 'text-white'">
                      {{ recCancel ? 'mic_off' : 'mic' }}
                    </span>
                    <p class="mt-2 text-white text-sm font-semibold tabular-nums">{{ recSeconds }}″</p>
                    <p class="mt-1 text-white/70 text-[11px] font-body">{{ recCancel ? '松开手指，取消发送' : '松开发送，上滑取消' }}</p>
                  </div>
                </div>
                <p v-if="tip" class="mt-1.5 text-xs font-body" :class="tipErr ? 'text-error' : 'text-success'">{{ tip }}</p>
              </div>
            </template>
          </div>
        </div>
      </div>
    </Transition>
    <!-- 图片灯箱预览：点击任意处，或下滑手势（跟手位移+背景淡出，超阈值松手）返回聊天。
         必须挂 imOpen 门槛：灯箱是窗口 div 的兄弟节点，否则窗口关闭后图片仍浮在最上层 -->
    <Transition name="im-fade">
      <div v-if="imOpen && lightbox" class="fixed inset-0 z-[90] bg-black/85 flex items-center justify-center p-6 sm:p-10 cursor-zoom-out touch-none select-none"
        :style="lbStyle"
        @click="lbClick" @pointerdown="lbDown" @pointermove="lbMove" @pointerup="lbUp" @pointercancel="lbUp">
        <img :src="lightbox" alt="预览" draggable="false" class="max-w-full max-h-full object-contain rounded-lg shadow-2xl">
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import api, { authMediaUrl } from '@/api'
import { auth, imOpen, imRefresher, imConversations, closeIm, bumpIm, store, entityList, entityStates, requestEntityRefresh, refreshIm, dashboardRev, avatarForUser, refreshUserProfiles } from '@/store'
import { dashboardCardCount, layoutKey, layoutKeyFor } from '@/utils/dashboard'
import { getDeviceId } from '@/utils/device'
import { getPrefs, putPrefs, invalidate } from '@/utils/prefs'
import { isApk } from '@/utils/serverConfig'
import { orientation } from '@/utils/orientation'
import { VoiceRecorder, WavRecorder, NativeWavRecorder } from '@/utils/recorder'
import { startCall } from '@/utils/call'
import { openEnvelope, withCrypto } from '@/utils/crypto'
import { useDismissable } from '@/composables/useDismissable'
import UiSelect from '@/components/ui/UiSelect.vue'

// APK 横屏：右侧是竖向底栏，消息浮窗向左让出竖栏宽度，避免遮住导航入口
const apkLandscape = computed(() => isApk && orientation.landscape && orientation.wide)

// ---- 对话代理选择（智家助手会话头部下拉）----
const haAgents = ref([])
const haAgentSel = ref('auto')
let agentsLoading = false
// HA TTS 引擎动态列表：与对话代理同刷新节奏（进入助手会话即拉取）
const haTts = ref([])
let ttsLoading = false

// agentLabel：下拉项文案——内置代理注明仅设备控制，LLM 代理显示原名
function agentLabel(a) {
  return a.builtin ? 'Home Assistant（内置·仅设备控制）' : (a.name || a.id)
}
// 对话代理下拉选项：智能选择 + 动态代理列表
const haAgentOptions = computed(() => [
  { label: '自动（优先 AI 代理）', value: 'auto' },
  ...haAgents.value.map((a) => ({ label: agentLabel(a), value: a.id })),
])

// 每次进入助手会话都重新拉取：HA 装/删 LLM 集成后列表自动跟随；
// 已保存的代理若已被删除（不在列表中），自动回退到智能选择并持久化
async function loadAgents() {
  if (agentsLoading) return
  agentsLoading = true
  try {
    const { data } = await api.getHaAgents()
    haAgents.value = data?.agents || []
    const sel = data?.selected || 'auto'
    if (sel !== 'auto' && !haAgents.value.some((a) => a.id === sel)) {
      haAgentSel.value = 'auto'
      putPrefs({ ha_assist_agent: 'auto' }).catch(() => {})
    } else {
      haAgentSel.value = sel
    }
  } catch { /* 失败保留旧列表，不打断会话 */ }
  agentsLoading = false
}

async function saveHaAgent() {
  try { await putPrefs({ ha_assist_agent: haAgentSel.value }) } catch { /* 静默：下条消息仍按旧代理 */ }
}

// 进入助手会话时拉取 HA TTS 引擎列表（装/删集成后列表自动跟随）；
// 已保存的 ha: 引擎若已被删除，自动回退智能选择并持久化
async function loadHaTts() {
  if (ttsLoading) return
  ttsLoading = true
  try {
    const { data } = await api.getHaTtsServices()
    haTts.value = data?.services || []
    const cur = ttsSel.value
    if (cur?.startsWith('ha:') && !haTts.value.some((t) => 'ha:' + t.id === cur)) {
      ttsSel.value = ''
      putPrefs({ [TTS_PREF_KEY]: '' }).catch(() => {})
    }
  } catch { /* 失败保留旧列表，不打断会话 */ }
  ttsLoading = false
}

// ---- TTS 朗读引擎快选（智家助手会话头部下拉）----
// 引擎存储格式：''=智能 / edge[:voice]（内置 Edge）/ sys（系统/浏览器自带）/ ha:<引擎ID>（HA 服务）。
// 旧格式兼容：browser→sys、local*→''（本地 MeloTTS 已移除）、auto→''。
// 按当前运行环境读写对应偏好键（网页 tts_engine，APK tts_engine_apk），两端口径一致。
const TTS_NATIVE = typeof window !== 'undefined' ? window.StickyKeeNative : null
const TTS_IS_APK = !!(TTS_NATIVE && typeof TTS_NATIVE.speakEdge === 'function')
const TTS_PREF_KEY = TTS_IS_APK ? 'tts_engine_apk' : 'tts_engine'

const EDGE_VOICES = [
  ['zh-CN-XiaoxiaoNeural', '晓晓（女·温柔）'], ['zh-CN-XiaoyiNeural', '晓伊（女·活泼）'],
  ['zh-CN-YunxiNeural', '云希（男·年轻）'], ['zh-CN-YunjianNeural', '云健（男·浑厚）'],
  ['zh-CN-YunyangNeural', '云扬（男·播音）'], ['zh-CN-YunxiaNeural', '云夏（男·少年）'],
  ['zh-CN-liaoning-XiaobeiNeural', '晓北（女·东北）'], ['zh-HK-HiuMaanNeural', '曉曼（女·粤语）'],
  ['zh-TW-HsiaoChenNeural', '曉臻（女·台湾）'],
]

const ttsSel = ref('')
let ttsPrefsLoaded = false

// 选项：智能选择 + 内置 Edge TTS（多音色）+ 系统/浏览器自带 + HA TTS 引擎（动态列表）
const ttsOptions = computed(() => {
  const o = [{ value: '', label: '朗读：智能选择（推荐）' }]
  o.push({ value: 'edge', label: '朗读：内置 Edge TTS · 晓晓（默认）' })
  for (const [v, l] of EDGE_VOICES) o.push({ value: 'edge:' + v, label: '朗读：Edge · ' + l })
  o.push({ value: 'sys', label: TTS_IS_APK ? '朗读：系统自带 TTS（离线）' : '朗读：浏览器自带语音' })
  for (const t of haTts.value) o.push({ value: 'ha:' + t.id, label: '朗读：HA · ' + (t.name || t.id) })
  const cur = ttsSel.value
  // 遗留值（如已删除的 HA 引擎）：保留占位供回显，loadHaTts 会自动回退
  if (cur && cur !== 'sys' && !o.some((x) => x.value === cur)) o.push({ value: cur, label: '朗读：HA 引擎 · ' + cur })
  return o
})

async function loadTTS() {
  if (ttsPrefsLoaded) return
  try {
    const { data } = await getPrefs()
    let v = String((TTS_IS_APK ? (data?.tts_engine_apk ?? data?.tts_engine) : data?.tts_engine) || '').trim()
    if (v === 'auto' || v.startsWith('local')) v = '' // 旧版智能选择 / 已移除的本地引擎 → 回退智能
    if (v === 'browser') v = 'sys' // 旧浏览器自带值 → 新统一值
    ttsSel.value = v
    ttsPrefsLoaded = true
  } catch { /* 读取失败保持默认，下次再试 */ }
}

async function saveTTS() {
  stopTTS() // 切换引擎立即生效：停掉当前朗读，下一条用新引擎
  try { await putPrefs({ [TTS_PREF_KEY]: ttsSel.value }) } catch { /* 静默：失败下次重选 */ }
  // 切换即试听：立刻用新引擎读一句测试语——切换是否生效当场可闻；
  // 新链路全部失败时也会 toast 具体是哪些引擎不可用，不再无声无息
  speak('你好，朗读引擎已切换。', 0)
}

// ASSISTANT 与后端保留虚拟用户名一致（handler.AssistantUser）。
const ASSISTANT = 'ha-assistant'
// 系统通知伪会话：与普通会话同级展示（微信「服务通知」式），不再单独分 Tab
const NOTIFY = '__notify__'
const isAssistant = computed(() => activeUser.value === ASSISTANT)
const isNotifyThread = computed(() => activeUser.value === NOTIFY)
function displayName(u) {
  if (u === ASSISTANT) return '智家助手'
  if (u === NOTIFY) return '系统通知'
  return u
}

// HA 持久通知：作为系统通知会话的内容来源
const notes = computed(() =>
  entityList.value.filter((e) => e && e.domain === 'persistent_notification')
)
function titleOf(n) { return String(n.attributes?.title || n.friendly_name || String(n.entity_id).split('.')[1] || '通知') }
function messageOf(n) { return String(n.attributes?.message ?? n.state ?? '') }
function timeOf(n) {
  const t = n.last_updated || n.last_changed || ''
  return t ? String(t).slice(5, 16).replace('T', ' ') : ''
}
function nid(n) { return String(n.attributes?.notification_id || String(n.entity_id).split('.')[1] || '') }
async function dismissNotice(n) {
  try {
    await api.callService(store.activeID, {
      domain: 'persistent_notification',
      service: 'dismiss',
      service_data: { notification_id: nid(n) },
    })
    requestEntityRefresh(300)
  } catch { /* 静默失败 */ }
}
function readAllNotices() { notes.value.forEach((n) => dismissNotice(n)) }

// convList 会话列表：智家助手固定置顶——后端已有历史则展示真实条目（含未读），
// 否则补一条占位，保证入口常显；系统通知紧跟在助手之后。
const convList = computed(() => {
  const list = Array.isArray(conversations.value) ? conversations.value : []
  const ex = list.find((c) => c.user === ASSISTANT)
  const rest = list.filter((c) => c.user !== ASSISTANT && c.user !== NOTIFY)
  const head = ex || {
    user: ASSISTANT, unread: 0, pending: 0,
    last: { type: 'text', content: '问天气 · 控设备 · 聊家常' },
  }
  const notify = {
    user: NOTIFY, unread: notes.value.length, pending: 0,
    last: notes.value.length ? { type: 'notice', content: titleOf(notes.value[0]) } : null,
  }
  return [head, notify, ...rest]
})

const conversations = imConversations
const activeUser = ref('')
const messages = ref([])
// 助手语音回复自动朗读：记录已朗读的消息 id，避免重复朗读历史
const lastSpokenId = ref(0)
const compose = ref('')
const busy = ref(false)
const showPicker = ref(false)
const tip = ref('')
const tipErr = ref(false)
const listEl = ref(null)
const showDevicePicker = ref(false)
const deviceCandidates = ref([])
const debrief = ref('')
// 图片消息 / 分页 / 撤回
const imgInput = ref(null)
const lightbox = ref('')
// 灯箱手势返回：下滑跟手位移，超过阈值松手返回聊天，否则回弹；
// 鼠标（桌面）不参与拖动，点击任意处仍可直接返回
const lbDy = ref(0)
const lbActive = ref(false)
let lbStartY = 0
let lbMoved = false
const LB_CLOSE = 96 // 松手返回阈值（px）
const lbStyle = computed(() => {
  const dy = lbDy.value
  const s = { transition: lbActive.value ? 'none' : 'transform .22s cubic-bezier(.22,.61,.36,1), opacity .22s ease' }
  if (dy > 0) {
    s.transform = `translateY(${dy}px) scale(${Math.max(0.88, 1 - dy / 1400)})`
    s.opacity = String(Math.max(0.15, 1 - dy / 380))
  }
  return s
})
function lbDown(e) {
  if (e.pointerType === 'mouse') return
  lbActive.value = true
  lbMoved = false
  lbStartY = e.clientY
}
function lbMove(e) {
  if (!lbActive.value) return
  const dy = e.clientY - lbStartY
  if (Math.abs(dy) > 10) lbMoved = true
  lbDy.value = Math.max(0, dy) // 仅下滑生效，上滑保持原位
}
function lbUp() {
  if (!lbActive.value) return
  lbActive.value = false
  if (lbDy.value > LB_CLOSE) closeLightbox() // 松手返回聊天
  else lbDy.value = 0 // 回弹
}
function lbClick() {
  if (lbMoved) { lbMoved = false; return } // 拖动结束后的 click 事件不触发关闭
  closeLightbox()
}
// 关闭灯箱：lightbox 是 const ref，必须写 .value（直接赋值会抛
// TypeError，导致触屏上点击/下滑松手都关不掉）；同时复位手势状态。
function closeLightbox() {
  lightbox.value = ''
  lbDy.value = 0
  lbActive.value = false
  lbMoved = false
}
// 系统返回手势退出看图：压栈在 imOpen 守卫之后，看图时返回先关图、再关窗口
useDismissable(() => !!lightbox.value, closeLightbox)
const hasMore = ref(false)
const loadingOlder = ref(false)
const PAGE = 50

// 浮窗为单列结构：列表与线程互斥切换（手机/桌面一致，类似客服气泡）。
// 会话列表可见：未进入会话时；消息线程可见：进入会话后。
const listVisible = computed(() => !activeUser.value)
const threadVisible = computed(() => !!activeUser.value)

function backToList() {
  activeUser.value = ''
  stopTTS()
}

// 系统返回手势：会话线程 → 会话列表 → 关闭浮层（与界面返回按钮一致）
function backClose() {
  if (threadVisible.value) { backToList(); return }
  closeIm()
}
useDismissable(() => imOpen.value, backClose)
let debriefTimer = null

// ============== 微信风格表情 ==============
// 微信经典表情短码 -> Unicode emoji（消息里出现 [微笑] 等文本时自动转成 emoji 显示）
const WX_EMOJI = {
  '微笑':'🙂','撇嘴':'🙁','色':'😍','发呆':'😳','得意':'😏','流泪':'😢','害羞':'😊',
  '闭嘴':'🤐','睡':'😴','大哭':'😭','尴尬':'😅','发怒':'😡','调皮':'😜','呲牙':'😁',
  '惊讶':'😮','难过':'😞','酷':'😎','冷汗':'😓','抓狂':'😫','吐':'🤪','偷笑':'🤭',
  '可爱':'🥰','白眼':'🙄','傲慢':'😤','饥饿':'😋','困':'🥱','惊恐':'😱','流汗':'😰',
  '憨笑':'😄','大兵':'🫡','奋斗':'💪','咒骂':'🤬','疑问':'❓','嘘':'🤫','晕':'😵',
  '折磨':'😣','衰':'😩','骷髅':'💀','敲打':'🔨','再见':'👋','擦汗':'😮‍💨','抠鼻':'👃',
  '鼓掌':'👏','糗大了':'🫣','坏笑':'😈','左哼哼':'😤','右哼哼':'😠','哈欠':'🥱',
  '鄙视':'👎','委屈':'🥺','快哭了':'🥹','阴险':'🤨','亲亲':'😘','吓':'😨','可怜':'😔',
  '菜刀':'🔪','西瓜':'🍉','啤酒':'🍺','篮球':'🏀','乒乓':'🏓','咖啡':'☕','饭':'🍚',
  '猪头':'🐷','玫瑰':'🌹','凋谢':'🥀','示爱':'❤️','爱心':'💗','心碎':'💔','蛋糕':'🎂',
  '闪电':'⚡','炸弹':'💣','刀':'🗡️','足球':'⚽','瓢虫':'🐞','便便':'💩','月亮':'🌙',
  '太阳':'☀️','礼物':'🎁','拥抱':'🤗','强':'👍','弱':'👎','握手':'🤝','胜利':'✌️',
  '抱拳':'🙏','勾引':'🤙','拳头':'👊','差劲':'🫵','爱你':'💘','NO':'🙅','OK':'🙆',
}
const CLASSIC_EMOJIS = Object.values(WX_EMOJI)
const WX_CODE_RE = new RegExp('\\[(' + Object.keys(WX_EMOJI).join('|') + ')\\]', 'g')

// 其余分类（Unicode emoji，零资源依赖）
const FACE_EMOJIS = ['😀','😃','😄','😁','😆','😅','🤣','😂','🙂','🙃','🫠','😊','😇','🥰','😍','🤩','😘','😗','☺️','😚','😙','🥲','😋','😛','😜','🤪','😝','🤑','🤗','🤭','🫢','🤫','🤔','🫣','🤨','😐','😑','😶','😏','😒','🙄','😬','🤥','😌','😔','😪','🤤','😴','😷','🤒','🤕','🤢','🤮','🤧','🥵','🥶','🥴','😵','🤯','🤠','🥳','🥸','😎','🤓','🧐','😕','🙁','☹️','😮','😯','😲','😳','🥺','🥹','😦','😧','😨','😰','😥','😢','😭','😱','😖','😣','😞','😓','😩','😫','🥱','😤','😡','😠','🤬','😈','👿','💀','💩','🤡','👹','👺','👻','👽','👾','🤖','😺','😸','😻','😼','😽','🙀','😿','😾']
const GESTURE_EMOJIS = ['👋','🤚','🖐️','✋','🖖','👌','🤌','🤏','✌️','🤞','🫰','🤟','🤘','🤙','👈','👉','👆','🖕','👇','☝️','🫵','👍','👎','✊','👊','🤛','🤜','👏','🙌','🫶','👐','🤲','🤝','🙏','✍️','💅','🤳','💪','🦾','🦿','🦵','🦶','👂','🦻','👃','🧠','🫀','🫁','🦷','🦴','👀','👁️','👅','👄','❤️','🧡','💛','💚','💙','💜','🖤','🤍','🤎','💔','❣️','💕','💞','💓','💗','💖','💘','💝','💟']
const ANIMAL_EMOJIS = ['🐶','🐱','🐭','🐹','🐰','🦊','🐻','🐼','🐨','🐯','🦁','🐮','🐷','🐽','🐸','🐵','🙈','🙉','🙊','🐒','🐔','🐧','🐦','🐤','🐣','🐥','🦆','🦅','🦉','🦇','🐺','🐗','🐴','🦄','🐝','🪱','🐛','🦋','🐌','🐞','🐜','🦟','🦗','🕷️','🦂','🐢','🐍','🦎','🦖','🦕','🐙','🦑','🦐','🦞','🦀','🐡','🐠','🐟','🐬','🐳','🐋','🦈','🐊','🐅','🐆','🦓','🦍','🐘','🦛','🦏','🐪','🐫','🦒','🦘','🐃','🐂','🐄','🐎','🐖','🐏','🐑','🦙','🐐','🦌','🐕','🐩','🐈','🐓','🦃','🦚','🦜','🦢','🦩','🕊️','🐇','🦝','🐁','🐀','🐿️','🦔','🌵','🎄','🌲','🌳','🌴','🪴','🌱','🌿','☘️','🍀','🌷','🌹','🥀','🌺','🌸','🌼','🌻','🍄']
const FOOD_EMOJIS = ['🍏','🍎','🍐','🍊','🍋','🍌','🍉','🍇','🍓','🫐','🍈','🍒','🍑','🥭','🍍','🥥','🥝','🍅','🍆','🥑','🥦','🥬','🥒','🌶️','🫑','🌽','🥕','🫒','🧄','🧅','🥔','🍠','🥐','🥯','🍞','🥖','🥨','🧀','🥚','🍳','🧈','🥞','🧇','🥓','🥩','🍗','🍖','🌭','🍔','🍟','🍕','🥪','🥙','🌮','🌯','🥗','🥘','🥫','🍝','🍜','🍲','🍛','🍣','🍱','🥟','🍤','🍙','🍚','🍘','🍥','🥮','🍢','🍡','🍧','🍨','🍦','🥧','🧁','🍰','🎂','🍮','🍭','🍬','🍫','🍿','🍩','🍪','🌰','🥜','🍯','🥛','🍼','🫖','☕','🍵','🧃','🥤','🧋','🍶','🍺','🍻','🥂','🍷','🥃','🍸','🍹']
const ACTIVITY_EMOJIS = ['⚽','🏀','🏈','⚾','🥎','🎾','🏐','🏉','🥏','🎱','🪀','🏓','🏸','🏒','🏑','🥍','🏏','🥅','⛳','🏹','🎣','🤿','🥊','🥋','🎿','⛷️','🏂','🪂','🏋️','🤼','🤸','⛹️','🤺','🤾','🏌️','🏇','🧘','🏄','🏊','🤽','🚣','🧗','🚵','🚴','🏆','🥇','🥈','🥉','🏅','🎖️','🏵️','🎗️','🎫','🎟️','🎪','🤹','🎭','🎨','🎬','🎤','🎧','🎼','🎹','🥁','🎷','🎺','🎸','🪕','🎻','🎲','♟️','🎯','🎳','🎮','🎰','🧩']
const TRAVEL_EMOJIS = ['🚗','🚕','🚙','🚌','🚎','🏎️','🚓','🚑','🚒','🚐','🛻','🚚','🚛','🚜','🛵','🏍️','🛺','🚲','🛴','🛹','🛼','🚏','🛣️','⛽','🚨','🚥','🚦','🚧','⚓','⛵','🚤','🛳️','⛴️','🛥️','🚢','✈️','🛩️','🛫','🛬','🪂','💺','🚁','🚟','🚠','🚡','🛰️','🚀','🛸','🎆','🎇','🌠','🌁','🌃','🏙️','🌄','🌅','🏞️','🌋','⛰️','🏔️','🗻','🏕️','⛺','🏖️','🏜️','🏝️','🗺️','🗾','🧭','🌍','🌎','🌏','🌐','🗽','🗼','🏰','🏯','🏟️','🎡','🎢','🎠','⛲','⛱️','🏖️']
const OBJECT_EMOJIS = ['⌚','📱','📲','💻','⌨️','🖥️','🖨️','🖱️','💾','💿','📀','📷','📸','📹','🎥','📽️','📞','☎️','📟','📠','📺','📻','🎙️','🎚️','🎛️','🧭','⏱️','⏲️','⏰','🕰️','⌛','⏳','📡','🔋','🔌','💡','🔦','🕯️','🪔','🧯','🛢️','💸','💵','💴','💶','💷','🪙','💰','💳','💎','⚖️','🧰','🔧','🔨','⚒️','🛠️','⛏️','🔩','⚙️','🧱','⛓️','🧲','🔫','💣','🧨','🪓','🔪','🗡️','⚔️','🛡️','🚬','⚰️','🪦','⚱️','🏺','🔮','📿','🧿','💈','⚗️','🔭','🔬','🩹','🩺','💊','💉','🩸','🧬','🦠','🧫','🧪','🌡️','🧹','🪠','🧺','🧻','🚽','🚰','🚿','🛁','🛀','🧼','🪥','🪒','🧽','🪣','🧴','🛎️','🔑','🗝️','🚪','🪑','🛋️','🛏️','🛌','🧸','🪆','🖼️','🪞','🪟','🛍️','🛒','🎁','🎈','🎏','🎀','🪄','🪅','🎊','🎉','🎎','🏮','🎐','🧧','✉️','📩','📨','📧','💌','📥','📤','📦','🏷️','📪','📫','📬','📭','📮','📯','📜','📃','📄','📑','📊','📈','📉','🗒️','🗓️','📆','📅','🗑️','📇','🗃️','🗳️','🗄️','📋','📁','📂','🗂️','📰','📓','📔','📒','📕','📗','📘','📙','📚','🔖','🧷','🔗','📎','🖇️','📐','📏','🧮','📌','📍','✂️','🖊️','🖋️','✒️','🖌️','🖍️','📝','✏️','🔍','🔎','🔏','🔐','🔒','🔓']
const SYMBOL_EMOJIS = ['❤️','🧡','💛','💚','💙','💜','🖤','🤍','🤎','💔','❣️','💕','💞','💓','💗','💖','💘','💝','💟','☮️','✝️','☪️','🕉️','☸️','🔯','🕎','☯️','☦️','🛐','⛎','♈','♉','♊','♋','♌','♍','♎','♏','♐','♑','♒','♓','🆔','⚛️','🉑','☢️','☣️','📴','📳','🈶','🈚','🈸','🈺','🈷️','✴️','🆚','💮','🉐','㊙️','㊗️','🈴','🈵','🈹','🈲','🅰️','🅱️','🆎','🆑','🅾️','🆘','❌','⭕','🛑','⛔','📛','🚫','💯','💢','♨️','🚷','🚯','🚳','🚱','🔞','📵','🚭','❗','❕','❓','❔','‼️','⁉️','🔅','🔆','〽️','⚠️','🚸','🔱','⚜️','🔰','♻️','✅','🈯','💹','❇️','✳️','❎','🌐','💠','Ⓜ️','🌀','💤','🏧','🚾','♿','🅿️','🛗','🈳','🈂️','🚹','🚺','🚼','⚧','🚻','🚮','🎦','📶','🈁','🔣','ℹ️','🔤','🔡','🔠','🆖','🆗','🆙','🆒','🆕','🆓','0️⃣','1️⃣','2️⃣','3️⃣','4️⃣','5️⃣','6️⃣','7️⃣','8️⃣','9️⃣','🔟','🔢','#️⃣','*️⃣','▶️','⏸️','⏯️','⏹️','⏺️','⏭️','⏮️','⏩','⏪','🔀','🔁','🔂','🔼','⏫','🔽','⏬']

const EMOJI_TABS = [
  { key: 'recent', icon: 'schedule' },
  { key: 'classic', glyph: '🙂' },
  { key: 'faces', glyph: '😀' },
  { key: 'gesture', glyph: '👍' },
  { key: 'animal', glyph: '🐻' },
  { key: 'food', glyph: '🍔' },
  { key: 'activity', glyph: '⚽' },
  { key: 'travel', glyph: '🚗' },
  { key: 'object', glyph: '💡' },
  { key: 'symbol', glyph: '❤️' },
]
const EMOJI_SET = {
  classic: CLASSIC_EMOJIS, faces: FACE_EMOJIS, gesture: GESTURE_EMOJIS, animal: ANIMAL_EMOJIS,
  food: FOOD_EMOJIS, activity: ACTIVITY_EMOJIS, travel: TRAVEL_EMOJIS, object: OBJECT_EMOJIS, symbol: SYMBOL_EMOJIS,
}

const showEmoji = ref(false)
const emojiCat = ref('classic')
const composeInput = ref(null)
const RECENT_KEY = 'im_emoji_recent'
const recentEmojis = ref([])
try { recentEmojis.value = JSON.parse(localStorage.getItem(RECENT_KEY) || '[]') } catch { recentEmojis.value = [] }
const panelEmojis = computed(() =>
  emojiCat.value === 'recent' ? recentEmojis.value : (EMOJI_SET[emojiCat.value] || CLASSIC_EMOJIS))

function pushRecent(e) {
  const list = [e, ...recentEmojis.value.filter((x) => x !== e)].slice(0, 24)
  recentEmojis.value = list
  try { localStorage.setItem(RECENT_KEY, JSON.stringify(list)) } catch {}
}
let suppressFocusClose = false
function insertEmoji(e) {
  pushRecent(e)
  const el = composeInput.value
  const focused = el && document.activeElement === el
  const start = focused ? el.selectionStart : compose.value.length
  const end = focused ? el.selectionEnd : start
  compose.value = compose.value.slice(0, start) + e + compose.value.slice(end)
  suppressFocusClose = true
  nextTick(() => {
    el?.focus()
    const pos = start + e.length
    try { el?.setSelectionRange(pos, pos) } catch {}
  })
}
function backspaceEmoji() {
  const el = composeInput.value
  const focused = el && document.activeElement === el
  const start = focused ? el.selectionStart : compose.value.length
  const end = focused ? el.selectionEnd : start
  if (!compose.value || (start === 0 && end === 0)) return
  let caret
  if (start !== end) {
    // 删除选区
    compose.value = compose.value.slice(0, start) + compose.value.slice(end)
    caret = start
  } else {
    // 删光标前一个完整字符（Array.from 正确处理 emoji 代理对/ZWJ 序列）
    const before = Array.from(compose.value.slice(0, start))
    before.pop()
    const head = before.join('')
    compose.value = head + compose.value.slice(start)
    caret = head.length
  }
  suppressFocusClose = true
  nextTick(() => {
    el?.focus()
    try { el?.setSelectionRange(caret, caret) } catch {}
  })
}

// 文本分段：普通文本 + emoji（识别微信短码 [微笑]）
function emojiSegments(text) {
  const src = String(text || '')
  if (!src) return []
  const segs = []
  let last = 0
  WX_CODE_RE.lastIndex = 0
  for (const m of src.matchAll(WX_CODE_RE)) {
    if (m.index > last) segs.push({ t: 't', v: src.slice(last, m.index) })
    segs.push({ t: 'e', v: WX_EMOJI[m[1]] })
    last = m.index + m[0].length
  }
  if (last < src.length) segs.push({ t: 't', v: src.slice(last) })
  return segs
}
// 整条消息只有 1~3 个 emoji（允许空白/变体符/ZWJ/肤色）时放大显示（同微信）
function emojiOnlyBig(segs) {
  if (!segs.length) return false
  const joined = segs.filter((s) => s.t === 'e').map((s) => s.v).join('')
  const plain = segs.filter((s) => s.t === 't').map((s) => s.v).join('').replace(/\s/g, '')
  if (plain) return false
  const chars = Array.from(joined).filter((ch) =>
    /\p{Extended_Pictographic}/u.test(ch) || ch === '\u200d' || /\uFE0F/.test(ch) || /[\u{1F3FB}-\u{1F3FF}]/u.test(ch))
  const pictos = chars.filter((ch) => /\p{Extended_Pictographic}/u.test(ch)).length
  return pictos >= 1 && pictos <= 3
}
const _segCache = new Map()
function segOf(text) {
  let r = _segCache.get(text)
  if (!r) {
    const segs = emojiSegments(text)
    r = { segs, big: emojiOnlyBig(segs) }
    _segCache.set(text, r)
    if (_segCache.size > 600) _segCache.clear()
  }
  return r
}
// 纯字符串版（会话列表预览用）
function plainEmoji(text) {
  return String(text || '').replace(WX_CODE_RE, (_, n) => WX_EMOJI[n] || '')
}

const DOMAIN_ICONS = {
  light: 'lightbulb', switch: 'toggle_on', fan: 'mode_fan_off', cover: 'blinds',
  climate: 'thermostat', media_player: 'speaker_group', sensor: 'sensors',
  binary_sensor: 'sensors_off', lock: 'lock', camera: 'videocam', vacuum: 'cleaning_services',
  button: 'radio_button_checked', script: 'play_circle', scene: 'image', automation: 'bolt',
  number: 'tune', select: 'arrow_drop_down_circle', event: 'date_range', person: 'person',
}
function domainIcon(domain) { return DOMAIN_ICONS[domain] || 'devices_other' }

let tipTimer = null
function toast(msg, err = false) {
  tip.value = msg; tipErr.value = err
  if (tipTimer) clearTimeout(tipTimer)
  tipTimer = setTimeout(() => (tip.value = ''), 5000)
}
function flash(marker) {
  debrief.value = marker
  if (debriefTimer) clearTimeout(debriefTimer)
  debriefTimer = setTimeout(() => (debrief.value = ''), 1800)
}

// 可选聊天对象：全部用户（去掉自己）。
const candidates = ref([])
async function loadCandidates() {
  try {
    const { data } = await api.listContacts()
    const list = Array.isArray(data) ? data : []
    candidates.value = list.filter((u) => u !== auth.user)
  } catch { candidates.value = [] }
}

// 展开选择器时重新拉取用户列表，保证刚新增的用户即时可选，无需刷新页面。
async function togglePicker() {
  showPicker.value = !showPicker.value
  if (showPicker.value) await loadCandidates()
}

function fmtTime(s) {
  if (!s) return ''
  const m = String(s).match(/(\d{2}):(\d{2})$/)
  return m ? `${m[1]}:${m[2]}` : String(s).slice(5, 16)
}

function lastPreview(c) {
  if (c.last?.status === 'recalled') return '消息已撤回'
  if (c.last?.type === 'notice') return c.last.content || '系统通知'
  if (c.last?.type === 'share') return `🖥 ${c.card_count || '?'} 张卡片的仪表盘 · ${shareLabel(c.last.status)}`
  if (c.last?.type === 'device') {
    const name = c.last.device?.name || c.last.device?.entity_id || '设备'
    return `📟 ${name}`
  }
  if (c.last?.type === 'image') return '🖼 图片'
  if (c.last?.type === 'audio') return '🎤 语音消息'
  return plainEmoji(c.last?.content) || '新消息'
}

function shareLabel(st) {
  return st === 'accepted' ? '已接受' : st === 'declined' ? '已拒绝' : '待处理'
}
function shareStatus(m) {
  if (m.from === auth.user) return `已发送给 ${m.to}（${shareLabel(m.status)}），接受后覆盖对方对应端仪表盘`
  return `${m.from} 分享了一份仪表盘，接受后会覆盖你 ${targetsLabel(m.targets)} 的现有排版`
}
function showActions(m) {
  return m.type === 'share' && m.status === 'pending' && m.from !== auth.user
}

// ===== 设备卡片 =====
function deviceMeta(m) {
  const d = m.device || {}
  const eid = d.entity_id || ''
  return { name: d.name || d.friendlyName || (eid.split('.')[1] || ''), entity_id: eid, domain: d.domain || (eid.split('.')[0] || ''), device_class: d.device_class || '', icon: d.icon || '' }
}
function deviceName(m) { return deviceMeta(m).name || '设备' }
function deviceEntityID(m) { return deviceMeta(m).entity_id }
function deviceAvailable(m) { return !!entityStates[deviceEntityID(m)] }
function deviceState(m) { return entityStates[deviceEntityID(m)] || null }
function deviceBusyState(m) { return deviceState(m)?.state }
function deviceTogglable(m) {
  const dom = deviceMeta(m).domain
  return ['light', 'switch', 'fan', 'cover', 'media_player', 'lock', 'vacuum', 'climate', 'automation', 'script'].includes(dom)
}
function deviceIcon(m) {
  const meta = deviceMeta(m)
  return meta.icon === '' ? domainIcon(meta.domain) : domainIcon(meta.domain)
}
function deviceStateText(m) {
  const st = deviceState(m)
  if (!st) return '尚未匹配到该设备在你实例中的实体'
  const s = st.state
  const on = ['on', 'open', 'playing', 'unlocked'].includes(s)
  if (s === 'on' || s === 'open' || s === 'playing' || s === 'unlocked') return '● 开启中'
  if (s === 'off' || s === 'closed' || s === 'locked') return '○ 已关闭'
  if (st.unit_of_measurement != null || st.unit) return `${s}${st.unit_of_measurement || st.unit || ''}`
  return String(s).charAt(0).toUpperCase() + String(s).slice(1)
}
function deviceStateTone(m) {
  const s = deviceState(m)?.state
  if (['on', 'open', 'playing', 'unlocked'].includes(s)) return 'text-success'
  if (s === 'off' || s === 'closed' || s === 'locked') return 'text-muted'
  return 'text-on-surface'
}
async function deviceToggle(m) {
  if (busy.value) return
  const eid = deviceEntityID(m)
  if (!store.activeID || !eid) return
  busy.value = true
  try {
    await api.toggle(store.activeID, eid)
    requestEntityRefresh(250)
    flash('done')
  } catch (e) { toast(e.message || '控制失败', true) }
  finally { busy.value = false }
}

// ===== 设备选择 =====
async function openDevicePicker() {
  showDevicePicker.value = !showDevicePicker.value
  showEmoji.value = false
  showPlus.value = false
  showGroupPicker.value = false
  showSharePanel.value = false
  if (showDevicePicker.value && !deviceCandidates.value.length) await reloadDevices()
}
async function reloadDevices() {
  deviceCandidates.value = []
  if (!store.ready || !store.activeID || store.activeID <= 0) return
  try {
    const { data } = await api.entities({ instance: store.activeID })
    deviceCandidates.value = Array.isArray(data)
      ? data.filter((e) => e.entity_id && ['light','switch','fan','cover','media_player','lock','vacuum','climate','automation','script'].includes(String(e.entity_id).split('.')[0]))
      : []
  } catch { deviceCandidates.value = [] }
}
async function sendDeviceCard(d) {
  if (busy.value || !activeUser.value) return
  busy.value = true
  try {
    const eid = d.entity_id
    const device = {
      entity_id: eid,
      name: d.friendly_name || (eid.split('.')[1] || eid),
      domain: eid.split('.')[0] || '',
      device_class: d.device_class || '',
      icon: d.icon || '',
    }
    await api.sendDevice(activeUser.value, device)
    showDevicePicker.value = false
    await loadMessages(activeUser.value)
    bumpIm()
    flash('done')
  } catch (e) { toast(e.message || '发送失败', true) }
  finally { busy.value = false }
}

async function loadMessages(user) {
  if (!user) return messages.value = []
  try {
    const { data } = await withCrypto(() => api.getMessages(user, PAGE))
    const plain = await openEnvelope(data)
    const list = Array.isArray(plain) ? plain : []
    messages.value = list
    hasMore.value = list.length >= PAGE
    scrollBottom()
  } catch { messages.value = [] }
}

// 向上加载更早消息：以当前最旧一条的 id 为游标；prepend 后保持视口停在原消息处
async function loadOlder() {
  if (loadingOlder.value || !activeUser.value || !messages.value.length) return
  loadingOlder.value = true
  const el = listEl.value
  const prevTop = el ? el.scrollTop : 0
  const prevHeight = el ? el.scrollHeight : 0
  try {
    const { data } = await withCrypto(() => api.getMessages(activeUser.value, PAGE, messages.value[0]?.id || 0))
    const olderRaw = await openEnvelope(data)
    const older = Array.isArray(olderRaw) ? olderRaw : []
    if (older.length) messages.value = [...older, ...messages.value]
    hasMore.value = older.length >= PAGE
    requestAnimationFrame(() => {
      if (listEl.value) listEl.value.scrollTop = listEl.value.scrollHeight - prevHeight + prevTop
    })
  } catch (e) { toast(e.message || '加载失败', true) }
  finally { loadingOlder.value = false }
}

// 图片发送：本地预校验大小 → FormData 上传 → 刷新线程
function pickImage() { showPlus.value = false; imgInput.value?.click() }

// 拍摄：调起相机（桌面端降级为普通选图）
function triggerCamera() { showPlus.value = false; camInput.value?.click() }

// ================= 微信式面板与语音模式（各面板互斥） =================
const voiceMode = ref(false)
const showPlus = ref(false)
const showGroupPicker = ref(false)
const groupSel = reactive({})
const groupCount = computed(() => Object.values(groupSel).filter(Boolean).length)

function closePanels() {
  // 插入/退格表情后程序重新聚焦输入框，不应因此关掉表情面板
  if (suppressFocusClose) { suppressFocusClose = false } else { showEmoji.value = false }
  showDevicePicker.value = false
  showPlus.value = false
  showGroupPicker.value = false
  showSharePanel.value = false
}
function toggleVoiceMode() { voiceMode.value = !voiceMode.value; closePanels() }
function toggleEmoji() {
  showEmoji.value = !showEmoji.value
  showDevicePicker.value = false
  showPlus.value = false
  showGroupPicker.value = false
  showSharePanel.value = false
}
function togglePlus() {
  showPlus.value = !showPlus.value
  showEmoji.value = false
  showDevicePicker.value = false
  showGroupPicker.value = false
  showSharePanel.value = false
}

// ================= 语音通话 =================
function beginOneCall() {
  if (!activeUser.value) return
  showPlus.value = false
  startCall([activeUser.value]).catch(() => {})
}
function openGroupPicker() {
  showGroupPicker.value = true
  showPlus.value = false
  showEmoji.value = false
  showDevicePicker.value = false
  showSharePanel.value = false
}
function toggleGroupUser(u) { groupSel[u] = !groupSel[u] }
async function startGroupCall() {
  const users = Object.keys(groupSel).filter((k) => groupSel[k])
  if (!users.length) { toast('请选择通话成员', true); return }
  showGroupPicker.value = false
  try { await startCall(users) } catch { /* 错误已提示 */ }
}

// ================= 按住说话（语音消息） =================
let recorder = null
// 按线程选择录制器：助手线程的语音走 HA Assist pipeline 识别，仅接受 WAV/PCM。
// http 非安全上下文（APK 内网地址）下 WebView 无 navigator.mediaDevices，
// MediaRecorder/AudioContext 采集不可用，统一回退原生录音（输出 WAV）。
function makeRecorder() {
  if (activeUser.value === ASSISTANT && WavRecorder.supported()) return new WavRecorder()
  if (VoiceRecorder.supported()) return new VoiceRecorder()
  return new NativeWavRecorder()
}
const recUI = ref(false)
const recCancel = ref(false)
const recSeconds = ref(0)
let recActive = false
let recTimer = null
let startY = 0
const CANCEL_PX = 60

async function recStart(e) {
  if (recActive || busy.value) return
  recorder = makeRecorder()
  try {
    await recorder.start()
  } catch (err) { recorder = null; toast('无法访问麦克风：' + (err.message || ''), true); return }
  recActive = true
  recUI.value = true
  recCancel.value = false
  recSeconds.value = 0
  let n = 0
  recTimer = setInterval(() => { n++; recSeconds.value = n }, 1000)
  const t = e.touches ? e.touches[0] : e
  startY = t.clientY
}
function recMove(e) {
  if (!recActive) return
  const t = e.touches ? e.touches[0] : e
  recCancel.value = (startY - t.clientY) > CANCEL_PX
}
async function finishRec(cancel) {
  if (!recActive) return
  recActive = false
  recUI.value = false
  if (recTimer) { clearInterval(recTimer); recTimer = null }
  if (!recorder) return
  if (cancel) { await recorder.cancel(); return }
  const r = await recorder.stop()
  if (!r) return
  if (r.durationSec < 1) { toast('说话时间太短', true); return }
  const form = new FormData()
  form.append('file', r.blob, 'voice' + r.ext)
  form.append('duration', String(r.durationSec))
  try {
    await api.sendAudio(activeUser.value, form)
    bumpIm()
    scrollBottom()
  } catch (err) { toast(err.message || '语音发送失败', true) }
}
function recEnd() { finishRec(recCancel.value) }
function recCancelOnly() { finishRec(true) }
function recEndIfActive() { if (recActive) finishRec(recCancel.value) }

// ================= 语音消息播放（单例）与波形 =================
const playingId = ref('')
let audioEl = null
function playAudio(m) {
  if (!audioEl) {
    audioEl = new Audio()
    audioEl.onended = () => { playingId.value = '' }
    audioEl.onerror = () => { playingId.value = ''; toast('语音播放失败', true) }
  }
  if (playingId.value === m.id) {
    audioEl.pause(); audioEl.currentTime = 0; playingId.value = ''
    return
  }
  audioEl.src = authMediaUrl(m.audio?.url)
  playingId.value = m.id
  audioEl.play().catch(() => { playingId.value = ''; toast('播放失败', true) })
}
// 助手文本回复语音朗读：优先用 HA 已配置的 TTS 引擎（高质量，可与豆包/阿里云等一致），
// 失败时回退浏览器原生 SpeechSynthesis。
let ttsSupported = typeof window !== 'undefined' && 'speechSynthesis' in window
let ttsAudio = null
const ttsPlayingId = ref(0)
let ttsSeq = 0 // 朗读代次：stopTTS/新一轮 speak 时递增，丢弃在途的异步合成结果
function stopTTS() {
  ttsSeq++
  if (ttsAudio) { try { ttsAudio.pause(); ttsAudio.currentTime = 0 } catch {} }
  if (ttsSupported) { try { window.speechSynthesis.cancel() } catch {} }
  // 停止 APK 原生：cancelTTS 中止合成/清空排队任务（新引擎立即生效），stopSystem 停系统朗读
  const native = typeof window !== 'undefined' ? window.StickyKeeNative : null
  if (native && typeof native.cancelTTS === 'function') {
    try { native.cancelTTS() } catch {}
  }
  if (native && typeof native.stopSystem === 'function') {
    try { native.stopSystem() } catch {}
  }
  ttsPlayingId.value = 0
}

// 异步调用 APK 原生 TTS（speakEdge2/speakSystem2）：合成/播报在原生执行，完成后
// 经 NativeBridge 派发 window 事件 stickykee-tts（{req, ok, audio, mime}）。避免旧同步
// 接口在合成期间阻塞 WebView JS 线程（整页冻结 1~30 秒）。超时/失败 resolve null。
// ok=true 即「已处理」（音频数据或系统 TTS 播报完成/被停止），无需携带音频内容。
function nativeTTSAsync(native, fnName, args, mime, timeoutMs = 60000) {
  return new Promise((resolve) => {
    if (!native || typeof native[fnName] !== 'function') { resolve(null); return }
    const req = 't' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6)
    let timer = null
    const cleanup = () => {
      window.removeEventListener('stickykee-tts', onEvt)
      if (timer) { clearTimeout(timer); timer = null }
    }
    const onEvt = (e) => {
      if (!e || !e.detail || e.detail.req !== req) return
      cleanup()
      resolve(e.detail.ok ? { b64: e.detail.audio || 'ack', mime: e.detail.mime || mime } : null)
    }
    timer = setTimeout(() => { cleanup(); resolve(null) }, timeoutMs || 60000)
    window.addEventListener('stickykee-tts', onEvt)
    try { native[fnName](...args, req) } catch { cleanup(); resolve(null) }
  })
}

async function speak(text, msgId = 0) {
  if (!text) return
  if (ttsPlayingId.value === msgId && msgId) { stopTTS(); return }
  stopTTS()
  const seq = ttsSeq
  if (msgId) ttsPlayingId.value = msgId

  const native = typeof window !== 'undefined' ? window.StickyKeeNative : null
  const prefs = getPrefs ? (await getPrefs())?.data : null
  const isApk = !!(native && typeof native.speakEdge === 'function')
  // 手机端与网页端分别读取各自的引擎设置；APK 未单独设置过（旧版数据）时回退旧的单值设置。
  // 兼容遗留值：local*（本地引擎已移除）与 auto → 智能选择；browser → sys
  let engine = String((isApk ? (prefs?.tts_engine_apk ?? prefs?.tts_engine) : prefs?.tts_engine) || '').trim()
  if (engine === 'auto' || engine.startsWith('local')) engine = ''
  if (engine === 'browser') engine = 'sys'
  if (seq !== ttsSeq) return // 读取设置期间被停止/换新朗读

  // 播放 Base64 音频的辅助函数
  const playB64 = (b64, mime) => {
    if (!ttsAudio) {
      ttsAudio = new Audio()
      ttsAudio.onended = () => { ttsPlayingId.value = 0 }
      ttsAudio.onerror = () => { ttsPlayingId.value = 0 }
    }
    ttsAudio.src = `data:${mime};base64,${b64}`
    return ttsAudio.play()
  }

  // ---- 路线 1：系统/浏览器自带语音（离线可用；APK 走原生 speakSystem，网页走 Web Speech API）----
  const tried = [] // 已失败引擎清单：所有路线都不通时 toast 展示，失败不再无声无息
  if (engine === 'sys') {
    if (isApk && native && typeof native.speakSystem2 === 'function') {
      // 系统 TTS 结果感知：初始化失败/缺中文语音数据 → ok:false 落到下一路线
      // （旧版 speakSystem 在国产 ROM 上静默无操作，「切换没效果、始终没声音」的根因）
      const r = await nativeTTSAsync(native, 'speakSystem2', [text], '', 600000)
      if (seq !== ttsSeq) return
      if (r) return
      tried.push('系统 TTS')
    } else if (isApk && native && typeof native.speakSystem === 'function') {
      try { native.speakSystem(text); return } catch { /* fallthrough */ }
    }
    if (ttsSupported) {
      try {
        window.speechSynthesis.cancel()
        const u = new SpeechSynthesisUtterance(text)
        u.lang = 'zh-CN'; u.rate = 1.0; u.pitch = 1.0
        const zh = window.speechSynthesis.getVoices().find((v) => /zh|Chinese|cmn/i.test(v.lang + v.name))
        if (zh) u.voice = zh
        u.onend = () => { ttsPlayingId.value = 0 }
        u.onerror = () => { ttsPlayingId.value = 0 }
        window.speechSynthesis.speak(u)
        return
      } catch { /* fallthrough */ }
    }
    // 自带语音不可用（APK WebView 无 speechSynthesis 且无 speakSystem）→ 落到智能选择
    engine = ''
  }

  // ---- 路线 2：APK 原生 Edge TTS（在线、不依赖后端，直连微软）----
  if (isApk && (engine === '' || engine.startsWith('edge'))) {
    try {
      const voice = engine.startsWith('edge:') ? engine.slice(5).trim() : 'zh-CN-XiaoxiaoNeural'
      let r = await nativeTTSAsync(native, 'speakEdge2', [text, voice || 'zh-CN-XiaoxiaoNeural'], 'audio/mpeg')
      if (seq !== ttsSeq) return
      if (!r && typeof native.speakEdge2 !== 'function') {
        const b64 = native.speakEdge(text, voice || 'zh-CN-XiaoxiaoNeural')
        r = b64 ? { b64, mime: 'audio/mpeg' } : null
      }
      if (r) { await playB64(r.b64, r.mime); return }
    } catch { /* fallthrough */ }
    tried.push('内置 Edge TTS')
  }

  // ---- 路线 3：后端 TTS（Edge TTS / HA TTS，engine 为空时智能选择）----
  // ha:<引擎ID> 摘掉前缀传后端（后端按 HA 引擎 ID 合成）；edge 音色参数仅 APK 原生使用
  try {
    const backendEngine = engine.startsWith('ha:') ? engine.slice(3) : (engine.startsWith('edge:') ? '' : engine)
    const res = await api.assistantTTS(text, backendEngine)
    const blob = res?.blob
    if (!blob || blob.size === 0) throw new Error('empty audio')
    if (seq !== ttsSeq) return // 合成期间被停止/换新朗读
    if (!ttsAudio) {
      ttsAudio = new Audio()
      ttsAudio.onended = () => { ttsPlayingId.value = 0 }
      ttsAudio.onerror = () => { ttsPlayingId.value = 0 }
    }
    ttsAudio.src = URL.createObjectURL(blob)
    await ttsAudio.play()
  } catch (err) {
    // 记录失败原因：此前完全静默，用户只能看到「没声音」而无从排查
    tried.push('服务端 TTS')
    console.warn('[TTS] 合成失败，尝试回退：', err?.message || err)
    // 回退 1：APK 系统 TTS（结果感知版；失败继续走下面的浏览器回退/最终提示，
    // 旧版调用后立即 return，系统引擎静默坏掉时整条链路无声无息）
    if (native && typeof native.speakSystem2 === 'function') {
      try {
        const r = await nativeTTSAsync(native, 'speakSystem2', [text], '', 600000)
        if (seq !== ttsSeq) return
        if (r) { toast('在线引擎朗读失败，已用系统语音：' + (err?.message || '')); return }
        tried.push('系统 TTS')
      } catch { tried.push('系统 TTS') }
    } else if (native && typeof native.speakSystem === 'function') {
      try { native.speakSystem(text); return } catch { /* fallthrough */ }
    }
    // 回退 2：浏览器原生 SpeechSynthesis
    if (ttsSupported) {
      try {
        const u = new SpeechSynthesisUtterance(text)
        u.lang = 'zh-CN'; u.rate = 1.0; u.pitch = 1.0
        const zh = window.speechSynthesis.getVoices().find((v) => /zh|Chinese|cmn/i.test(v.lang + v.name))
        if (zh) u.voice = zh
        u.onend = () => { ttsPlayingId.value = 0 }
        window.speechSynthesis.speak(u)
        // 系统自带音色质量差，提示一次本次走了回退，便于用户调整引擎设置
        toast('高质量引擎不可用，已用系统语音朗读：' + (err?.message || '合成失败'))
      } catch { ttsPlayingId.value = 0 }
    } else {
      ttsPlayingId.value = 0
      toast('朗读失败：' + (tried.join('、') || '全部引擎') + ' 均不可用，请检查网络或系统 TTS', true)
    }
  }
}
function speakMessage(m) {
  if (m && m.content) speak(m.content, Number(m.id))
}
// 监听消息：新到的助手文本消息自动朗读
watch(messages, (list) => {
  if (activeUser.value !== ASSISTANT) return
  const last = list[list.length - 1]
  if (last && last.from === ASSISTANT && last.type === 'text' && Number(last.id) > lastSpokenId.value) {
    lastSpokenId.value = Number(last.id)
    speak(last.content, Number(last.id))
  }
})
// 波形条高度：消息 id + 位置生成稳定伪随机（5~18px）
function waveBar(m, i) {
  let h = (Number(m.id) || 0) + i * 7
  h = (h * 9301 + 49297) % 233280
  return 5 + (h / 233280) * 13
}
async function onPickImage(e) {
  const file = e.target.files?.[0]
  e.target.value = ''
  if (!file || !activeUser.value) return
  // 图片不再限制大小（服务端同步放开；语音仍保留 8MB 限制）
  const form = new FormData()
  form.append('file', file)
  busy.value = true
  try {
    await api.sendImage(activeUser.value, form)
    await loadMessages(activeUser.value)
    bumpIm()
  } catch (err2) { toast(err2.message || '图片发送失败', true) }
  finally { busy.value = false }
}

// 撤回自己的文本/图片消息
async function doRecall(m) {
  if (busy.value) return
  busy.value = true
  try {
    await api.recallMessage(m.id)
    await loadMessages(activeUser.value)
    bumpIm()
  } catch (e) { toast(e.message || '撤回失败', true) }
  finally { busy.value = false }
}

function scrollBottom() {
  requestAnimationFrame(() => {
    if (listEl.value) listEl.value.scrollTop = listEl.value.scrollHeight
  })
}

async function openConv(user) {
  activeUser.value = user
  showPicker.value = false
  if (user === NOTIFY) return // 系统通知没有消息线程，直接展示通知列表
  if (user === ASSISTANT) { voiceMode.value = false; loadAgents(); loadHaTts(); loadTTS() } // 首次打开助手会话时拉取代理/朗读引擎
  await loadMessages(user)
  // 进入会话时把 lastSpokenId 设为已有最后一条助手消息 id，避免朗读历史
  const last = messages.value[messages.value.length - 1]
  lastSpokenId.value = last && last.from === ASSISTANT ? Number(last.id) : 0
  try { await api.markMessageRead(user) } catch {}
  bumpIm()
}
function startChat(user) {
  openConv(user)
}

async function send() {
  const t = compose.value.trim()
  if (!t || !activeUser.value || busy.value) return
  busy.value = true
  // 本地即时回显：不等服务器（助手消息需等 LLM 回复，可能数秒），避免"像卡了"
  const pending = { id: -Date.now(), from: auth.user, to: activeUser.value, type: 'text', content: t, created_at: new Date().toISOString(), read: false }
  messages.value.push(pending)
  compose.value = ''
  scrollBottom()
  try {
    await api.sendMessage(activeUser.value, t)
    await loadMessages(activeUser.value) // 用服务器权威数据替换本地回显
    bumpIm()
  } catch (e) {
    messages.value = messages.value.filter((m) => m.id !== pending.id)
    toast(e.message || '发送失败', true)
  }
  finally { busy.value = false }
}

// ===== 仪表盘共享（目标端选择） =====
// 本端布局键：Web 端分享 Web 端排版，手机端分享手机端排版（与首页双端独立布局一致）
const myDashKey = layoutKey(isApk)
const showSharePanel = ref(false)
const shareDash = ref('')
const shareCardCount = ref(0)
const shareSel = reactive({ web: false, apk: false })
const shareTargetLabels = { web: 'Web 端', apk: '手机端', native: '原生 APK' }
function targetsLabel(targets) {
  const list = Array.isArray(targets) && targets.length ? targets : ['web'] // 旧消息无 targets：历史行为仅 Web 端
  return list.map((t) => shareTargetLabels[t] || t).join('、')
}

async function share() {
  if (!activeUser.value || busy.value) return
  showPlus.value = false
  try {
    const { data } = await getPrefs()
    // 手机端实际排版存于本机键 dashboard_apk_<deviceId>（ApkDashPane 保存路径），
    // 分享取值必须与显示回退链一致：本机键 → 全局回退键 → Web 端键。
    // 否则手机端有独立排版时（本机键非空、全局键为空）会错拿 Web 端布局去分享。
    const dash = (isApk
      ? data?.[layoutKeyFor(getDeviceId())] || data?.dashboard_apk || data?.dashboard
      : data?.[myDashKey]) || ''
    const n = dashboardCardCount(dash)
    if (!dash || n === 0) {
      toast(`当前${isApk ? '手机' : 'Web'}端仪表盘为空，请先在首页编辑并保存`, true)
      return
    }
    shareDash.value = dash
    shareCardCount.value = n
    // 默认勾选当前所在端
    shareSel.web = !isApk
    shareSel.apk = !!isApk
    showEmoji.value = false
    showDevicePicker.value = false
    showGroupPicker.value = false
    showSharePanel.value = true
  } catch { toast('读取仪表盘失败', true) }
}
async function confirmShare() {
  const targets = Object.keys(shareSel).filter((k) => shareSel[k])
  if (!targets.length) { toast('请至少选择一个目标端', true); return }
  if (!activeUser.value || busy.value) return
  busy.value = true
  try {
    await api.sendShare(activeUser.value, shareDash.value, targets)
    showSharePanel.value = false
    await loadMessages(activeUser.value)
    bumpIm()
    toast(`仪表盘已共享给对方（${targetsLabel(targets)}）`)
  } catch (e) { toast(e.message || '共享失败', true) }
  finally { busy.value = false }
}

async function doAccept(m) {
  busy.value = true
  try {
    await api.acceptShare(m.id)
    // 接受共享走的是消息 API，不会失效 /prefs 的 TTL 缓存；这里主动作废并递增仪表盘版本，
    // 保证回到主页时读到的就是刚接受的服务端布局（不依赖 WS 广播及时到达）。
    invalidate()
    dashboardRev.value++
    await loadMessages(activeUser.value)
    bumpIm()
    toast(`已接受（覆盖${targetsLabel(m.targets)}仪表盘），回到首页即可看到新排版`)
  } catch (e) { toast(e.message || '接受失败', true) }
  finally { busy.value = false }
}
async function doDecline(m) {
  busy.value = true
  try {
    await api.declineShare(m.id)
    await loadMessages(activeUser.value)
    bumpIm()
  } catch (e) { toast(e.message || '操作失败', true) }
  finally { busy.value = false }
}

// 外部刷新信号：重拉会话，若在线程中则同步刷新消息。
watch(imRefresher, async () => {
  if (!imOpen.value) return
  if (activeUser.value) await loadMessages(activeUser.value)
})

// 线程保持打开期间，对方/助手的新消息到达时：store 收到 WS im 事件只刷新会话列表、
// 不 bump imRefresher，故这里监听「当前会话最后一条消息 id」的变化，自动重载消息并
// 标记已读，再直接 refreshIm 清角标（不 bump，避免 watcher 循环）。
// 否则用户正看着新消息（典型：助手问答的回复），顶栏与列表仍提示未读。
watch(
  () => imConversations.value.find((c) => c.user === activeUser.value)?.last?.id || 0,
  async (id, old) => {
    if (!imOpen.value || !activeUser.value || !id) return
    if (old == null || id <= old) return
    await loadMessages(activeUser.value)
    try {
      await api.markMessageRead(activeUser.value)
      await refreshIm()
    } catch { /* 忽略：下次打开该会话时 openConv 会补标 */ }
  },
)

// 打开抽屉时重拉可选用户（用户可能在别处新增过），关闭时收起选择器。
watch(imOpen, async (open) => {
  if (!open) { showPicker.value = false; closeLightbox(); return }
  await loadCandidates()
})

onMounted(async () => {
  await loadCandidates()
  refreshUserProfiles() // 会话/消息头像：拉取一次用户资料（失败静默，回退默认图标）
  bumpIm()
})
onBeforeUnmount(() => {
  if (tipTimer) clearTimeout(tipTimer)
  if (debriefTimer) clearTimeout(debriefTimer)
  if (audioEl) { audioEl.pause(); audioEl.src = '' }
  if (recActive) recorder.cancel()
  stopTTS()
})
</script>

<style>
.im-fade-enter-active, .im-fade-leave-active { transition: opacity .2s ease; }
.im-fade-enter-from, .im-fade-leave-to { opacity: 0; }
/* 手机端底部浮层避开系统手势条（--sai-bottom 由原生壳注入） */
@media (max-width: 639px) {
  /* 手机端贴边抽屉：左右下贴屏幕边缘，仅内边距避让手势条 */
  .im-card-in { bottom: 0 !important; padding-bottom: var(--sai-bottom); }
}
.im-pop-enter-active { transition: opacity .15s ease, transform .15s ease; }
.im-pop-leave-active { transition: opacity .12s ease, transform .12s ease; }
.im-pop-enter-from, .im-pop-leave-to { opacity: 0; transform: translateY(-4px); }
/* 助手「思考中」三点跳动 */
@keyframes coBounce {
  0%, 60%, 100% { transform: translateY(0); opacity: .4; }
  30% { transform: translateY(-4px); opacity: 1; }
}
.animate-co-bounce { animation: coBounce 1.2s ease-in-out infinite; }

/* 抽屉弹出/收回动画统一由 main.css 的 .drawer-sheet-* 提供（与消息中心一致） */
</style>