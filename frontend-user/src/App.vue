<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, getToken } from './api/http'
import { startCareChatRealtime, stopCareChatRealtime, onCareChatEvent } from './shared/care-chat-realtime'
import {
  getKeyboardInset,
  onKeyboardInsetChange,
  resetAppViewportBaseline,
  startAppViewportWatch,
  syncAppViewportHeight,
} from './shared/app-viewport'
import { debounce } from './shared/debounce'
import TransparentCutoutImg from './shared/TransparentCutoutImg.vue'
import aiAssistantAvatar from './assets/images/ai-assistant-avatar.jpg'

const route = useRoute()
const router = useRouter()
const showTab = computed(() => !route.meta.hideTab && !route.meta.public)
/** 沟通 / AI 助手：锁死外层滚动，只允许页内列表滚，避免键盘把整页顶飞 */
const lockViewport = computed(
  () =>
    showTab.value &&
    (route.path === '/chat' ||
      route.path.startsWith('/care-chat') ||
      route.path === '/assistant' ||
      route.path.startsWith('/assistant/')),
)
/**
 * 仅在有输入框的沟通/助手页，键盘弹出时才藏 Dock。
 * 首页等 Tab 页若因 visualViewport 抖动误判「键盘开着」，会导致底栏永久消失。
 */
const hideDockForKeyboard = computed(
  () =>
    route.path === '/chat' ||
    route.path.startsWith('/care-chat') ||
    route.path === '/assistant' ||
    route.path.startsWith('/assistant/'),
)
/** 键盘弹出（且当前页需要让位）时隐藏 Dock */
const kbOpen = ref(false)
const dockHiddenByKeyboard = computed(() => hideDockForKeyboard.value && kbOpen.value)
const plusOpen = ref(false)
const chatBadge = ref(0)
let unsubChat: (() => void) | null = null

/** 底栏：首页 · 健康 · AI助手 · 沟通 · 我的（中间为健康助手，记录从首页/健康进入） */
const TABS = [
  { key: 'home', label: '首页', to: '/home', match: ['/home'] },
  { key: 'health', label: '健康', to: '/health', match: ['/health'] },
  { key: 'assistant', label: 'AI助手', to: '/assistant', match: ['/assistant'] },
  { key: 'chat', label: '沟通', to: '/chat', match: ['/chat', '/care-chat'] },
  { key: 'me', label: '我的', to: '/me', match: ['/me'] },
] as const

/** v11：记一笔 4×2，顺序对齐原型 */
const PLUS_ITEMS = [
  { key: 'bmi', label: '体重', icon: 'balance', path: '/health/bmi', tone: 't-weight' },
  { key: 'bp', label: '血压', icon: 'activity', path: '/health/bp', tone: 't-bp' },
  { key: 'glucose', label: '血糖', icon: 'drop', path: '/health/glucose', tone: 't-sugar' },
  { key: 'med', label: '用药', icon: 'pill', path: '/medications', tone: 't-med' },
  { key: 'diet', label: '饮食', icon: 'food', path: '/diet', tone: 't-diet' },
  { key: 'exercise', label: '运动', icon: 'walk', path: '/exercise', tone: 't-move' },
  { key: 'sleep', label: '睡眠', icon: 'moon', path: '/sleep', tone: 't-sleep' },
  { key: 'mood', label: '心情', icon: 'smile', path: '/mood', tone: 't-mood' },
] as const

const TAB_ICONS: Record<string, string> = {
  home: '<path d="M4 10.5L12 4l8 6.5V20a1 1 0 01-1 1h-5v-6H10v6H5a1 1 0 01-1-1z"/>',
  health:
    '<path d="M4 14c2-6 5-9 8-9s6 3 8 9"/><path d="M8 14h.01M12 14h.01M16 14h.01"/><path d="M6 18h12"/>',
  chat: '<path d="M5 6h14a2 2 0 012 2v7a2 2 0 01-2 2h-6l-4 3v-3H5a2 2 0 01-2-2V8a2 2 0 012-2z"/>',
  /** 双耳机器人线性图标（白描线，用于品牌绿圆钮） */
  assistant:
    '<rect x="7" y="8" width="10" height="9" rx="3.2"/><circle cx="6.2" cy="12.2" r="1.5"/><circle cx="17.8" cy="12.2" r="1.5"/><circle cx="10" cy="12.2" r="1.1" fill="currentColor" stroke="none"/><circle cx="14" cy="12.2" r="1.1" fill="currentColor" stroke="none"/><path d="M10.2 15.2h3.6"/>',
  me: '<circle cx="12" cy="8" r="3.5"/><path d="M5 19c1.5-3.5 4-5 7-5s5.5 1.5 7 5"/>',
}

/** 与首页日记卡同源的线性图标 */
const PLUS_ICONS: Record<(typeof PLUS_ITEMS)[number]['icon'], string> = {
  food: '<path d="M6 3v8M9 3v8M6 7h3M7.5 11v10M16 3c-1.6 0-2.5 1.5-2.5 3.5S15 10 16 10v11M16 3c1.4 0 2.5 1.5 2.5 3.5S17.5 10 16 10"/>',
  pill: '<rect x="3" y="9" width="18" height="6" rx="3"/><path d="M12 9v6"/>',
  activity:
    '<path d="M3 12h4"/><rect x="7" y="6.5" width="10" height="11" rx="2.2"/><path d="M7 11.4h10"/><path d="M17 12h4"/>',
  drop: '<path d="M12 4.2C9.4 7.6 7.6 10 7.6 12.6a4.4 4.4 0 108.8 0c0-2.6-1.8-5-4.4-8.4z"/>',
  walk: '<circle cx="13" cy="4.5" r="1.6"/><path d="M11.5 8l-1.5 6 3 1.5 1.5-3 2 1.8M8 21l3-7M14.5 15.5L16 21"/>',
  balance:
    '<rect x="5.2" y="6.2" width="13.6" height="11.6" rx="2.4"/><circle cx="12" cy="12" r="2.5"/><path d="M12 12l1.6-1.4"/>',
  moon: '<path d="M20 13.5A8 8 0 019.5 4 7 7 0 1020 13.5z"/>',
  smile:
    '<circle cx="12" cy="12" r="8.5"/><path d="M8.5 13.5a4 4 0 007 0"/><circle cx="9" cy="9.6" r=".9" fill="currentColor"/><circle cx="15" cy="9.6" r=".9" fill="currentColor"/>',
}

const activeTab = computed(() => {
  const p = route.path
  // 首页优先：避免 `/` 重定向前或异常路径误命中其他 Tab
  if (p === '/' || p === '/home' || p.startsWith('/home/')) return 'home'
  if (p === '/assistant' || p.startsWith('/assistant/')) return 'assistant'
  if (p === '/chat' || p.startsWith('/chat/') || p.startsWith('/care-chat')) return 'chat'
  if (p === '/health' || p.startsWith('/health/')) return 'health'
  if (p === '/me' || p.startsWith('/me/')) return 'me'
  return TABS.find((t) => t.match.some((m) => p === m || p.startsWith(m + '/')))?.key || ''
})

function goTab(to: string) {
  if (route.path === to) return
  void router.replace(to)
}

function syncCareChatRealtime() {
  if (route.meta.public || !getToken()) {
    stopCareChatRealtime()
    return
  }
  startCareChatRealtime()
}

async function loadChatBadge() {
  if (!getToken() || route.meta.public) {
    chatBadge.value = 0
    return
  }
  try {
    const [chatRes, noticeRes] = await Promise.all([
      api<{ data: { count?: number } }>('/api/c/v1/care-chat/unread-count').catch(() => null),
      api<{ data: { count?: number } }>('/api/c/v1/notifications/unread-count').catch(() => null),
    ])
    chatBadge.value =
      Number(chatRes?.data?.count || 0) + Number(noticeRes?.data?.count || 0)
  } catch {
    chatBadge.value = 0
  }
}

const scheduleBadge = debounce(() => {
  void loadChatBadge()
}, 400)

function onPlusItem(item: (typeof PLUS_ITEMS)[number]) {
  plusOpen.value = false
  void router.push(item.path)
}

function openRecordHub() {
  plusOpen.value = false
  if (route.path === '/record-hub') return
  void router.push('/record-hub')
}

function onOpenPlusEvent() {
  openRecordHub()
}

let stopViewportWatch: (() => void) | null = null
let stopKeyboardWatch: (() => void) | null = null

function syncShellScrollLock() {
  document.documentElement.classList.toggle('hx-tab-shell', showTab.value)
}

onMounted(() => {
  stopViewportWatch = startAppViewportWatch()
  kbOpen.value = getKeyboardInset() > 0
  stopKeyboardWatch = onKeyboardInsetChange(() => {
    kbOpen.value = getKeyboardInset() > 0
  })
  syncShellScrollLock()
  syncCareChatRealtime()
  void loadChatBadge()
  unsubChat = onCareChatEvent(() => scheduleBadge())
  window.addEventListener('healix:open-plus', onOpenPlusEvent)
})

watch(
  () => [route.path, !!route.meta.public, showTab.value] as const,
  ([, , tabVisible], prev) => {
    plusOpen.value = false
    syncShellScrollLock()
    syncCareChatRealtime()
    if (showTab.value) void loadChatBadge()
    // 从隐藏底栏页（如就诊人卡片）回到 Tab 页：重置视口基线，避免 Dock 被 kb-open 误藏
    const wasHidden = prev ? !prev[2] : false
    if (tabVisible && wasHidden) {
      kbOpen.value = false
      resetAppViewportBaseline()
    } else {
      syncAppViewportHeight()
      kbOpen.value = hideDockForKeyboard.value && getKeyboardInset() > 0
    }
  },
)

onBeforeUnmount(() => {
  stopViewportWatch?.()
  stopViewportWatch = null
  stopKeyboardWatch?.()
  stopKeyboardWatch = null
  document.documentElement.classList.remove('hx-tab-shell')
  scheduleBadge.cancel()
  unsubChat?.()
  unsubChat = null
  window.removeEventListener('healix:open-plus', onOpenPlusEvent)
})
</script>

<template>
  <div
    class="app-shell"
    :class="{ 'with-tab': showTab, 'lock-chat': lockViewport, 'kb-open': dockHiddenByKeyboard }"
  >
    <main class="page-body" :class="{ 'lock-viewport': lockViewport }">
      <RouterView />
    </main>

    <van-popup
      v-model:show="plusOpen"
      position="bottom"
      round
      teleport="body"
      :z-index="3000"
      :style="{ padding: '12px 16px calc(28px + env(safe-area-inset-bottom, 0px))' }"
    >
      <div class="plus-sheet">
        <div class="plus-handle" />
        <h3>记一笔</h3>
        <p class="plus-sub">选一项，快速完成记录</p>
        <div class="plus-grid">
          <button
            v-for="item in PLUS_ITEMS"
            :key="item.key"
            type="button"
            class="plus-item"
            @click="onPlusItem(item)"
          >
            <span class="plus-ico" :class="item.tone" aria-hidden="true">
              <svg class="plus-ic" viewBox="0 0 24 24" v-html="PLUS_ICONS[item.icon]" />
            </span>
            <em>{{ item.label }}</em>
          </button>
        </div>
        <button type="button" class="plus-close" @click="plusOpen = false">关闭</button>
      </div>
    </van-popup>

    <nav v-if="showTab" class="dock" aria-label="主导航">
      <button
        v-for="t in TABS"
        :key="t.key"
        type="button"
        class="dock-tab"
        :class="{ on: activeTab === t.key, ai: t.key === 'assistant' }"
        :data-key="t.key"
        @click="goTab(t.to)"
      >
        <span v-if="t.key === 'assistant'" class="dock-ai" aria-hidden="true">
          <TransparentCutoutImg
            :src="aiAssistantAvatar"
            mode="avatar"
            img-class="dock-ai-face"
          />
        </span>
        <svg v-else class="dock-ic" viewBox="0 0 24 24" v-html="TAB_ICONS[t.key]" />
        <span>{{ t.label }}</span>
        <em
          v-if="t.key === 'chat' && chatBadge > 0"
          class="dock-badge"
        >{{ chatBadge > 99 ? '99+' : chatBadge }}</em>
      </button>
    </nav>
  </div>
</template>

<style scoped>
.app-shell {
  min-height: 100vh;
  max-width: 375px;
  margin: 0 auto;
  background: var(--hx-bg);
  position: relative;
}
/*
 * 有底栏时不用 position:fixed：微信 iOS WKWebView 里，页面内容常盖住 fixed 底栏触摸。
 * 改为整页 flex：主区滚动、Dock 占流式底部，从根上避免叠层抢点。
 */
.app-shell.with-tab {
  display: flex;
  flex-direction: column;
  /* --hx-app-height 由 app-viewport.ts 写入，专治微信 iOS 100vh 虚高 */
  height: var(--hx-app-height, 100dvh);
  min-height: var(--hx-app-height, 100dvh);
  max-height: var(--hx-app-height, 100dvh);
  overflow: hidden;
}
/*
 * 沟通 / AI 助手（及键盘打开时）：壳层跟随 visualViewport.offsetTop，
 * 抵消 iOS 聚焦输入时的视口上滚，避免整页被顶飞。
 */
.app-shell.with-tab.lock-chat,
.app-shell.with-tab.kb-open {
  transform: translate3d(0, var(--hx-vv-top, 0px), 0);
  transform-origin: top center;
}
.page-body {
  min-height: 100vh;
}
.with-tab .page-body {
  flex: 1 1 auto;
  min-height: 0;
  height: auto;
  overflow-x: hidden;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  /* 仅给中间 + 上浮留一点空隙；底栏已在文档流中，不再预留 120px */
  padding-bottom: 12px;
  box-sizing: border-box;
}
/* 沟通页：外层不再滚动，高度交给内部 flex */
.app-shell.lock-chat {
  overflow: hidden;
}
.page-body.lock-viewport {
  flex: 1 1 auto;
  min-height: 0;
  height: auto;
  padding-bottom: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  background: #f3f6f9;
}
.page-body.lock-viewport > * {
  flex: 1;
  min-height: 0;
}

.dock {
  position: relative;
  left: auto;
  right: auto;
  bottom: auto;
  flex: none;
  width: 100%;
  z-index: 20;
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  align-items: end;
  gap: 0;
  padding: 6px 4px calc(10px + env(safe-area-inset-bottom, 0px));
  background: #ffffff;
  border-top: 0;
  box-shadow: 0 -4px 16px rgba(149, 157, 165, 0.08);
  box-sizing: border-box;
  touch-action: manipulation;
}
/* 键盘弹出：收起 Dock，避免与输入区抢高度、整页被顶起 */
.app-shell.kb-open .dock {
  display: none;
}
.dock-tab {
  position: relative;
  z-index: 2;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-height: 46px;
  padding: 4px 0 2px;
  border: 0;
  background: transparent;
  color: #94a3b8;
  font-size: 11px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: color 0.15s ease;
  touch-action: manipulation;
  -webkit-tap-highlight-color: transparent;
}
.dock-tab.on {
  color: #239B72;
  font-weight: 700;
}
.dock-ic {
  width: 20px;
  height: 20px;
  padding: 5px;
  box-sizing: content-box;
  border-radius: 50%;
  background: transparent;
  color: #94a3b8;
  stroke: currentColor;
  fill: none;
  stroke-width: 1.5;
  stroke-linecap: round;
  stroke-linejoin: round;
  transition: background 0.15s ease, color 0.15s ease;
  pointer-events: none;
}
.dock-tab.on .dock-ic {
  background: #239B72;
  color: #fff;
  stroke: currentColor;
  fill: none;
  stroke-width: 1.5;
}
/* 首页选中：实心房子 */
.dock-tab.on[data-key='home'] .dock-ic {
  fill: currentColor;
  stroke: none;
}
/* 中间 AI 助手：略缩小凸起，减弱光晕，与其他 Tab 更协调（Step 3） */
.dock-tab.ai .dock-ai {
  width: 42px;
  height: 42px;
  margin-top: -10px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  overflow: hidden;
  background: #e8f6f1;
  box-shadow:
    0 3px 10px rgba(35, 155, 114, 0.18),
    0 0 0 3px rgba(35, 155, 114, 0.06);
}
.dock-tab.ai .dock-ai :deep(.dock-ai-face) {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 28%;
  display: block;
  background: transparent;
}
.dock-tab.ai.on .dock-ai {
  box-shadow:
    0 4px 12px rgba(35, 155, 114, 0.22),
    0 0 0 3px rgba(35, 155, 114, 0.1);
}
.dock-tab.ai.on {
  color: #239B72;
}
.dock-badge {
  position: absolute;
  /* 贴合消息气泡图标右上角：略下移，避免角标「飘」在图标上方 */
  top: 4px;
  right: calc(50% - 18px);
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--hx-danger);
  color: #fff;
  font-size: 10px;
  font-weight: 900;
  font-style: normal;
  display: grid;
  place-items: center;
  border: 2px solid #fff;
  box-sizing: border-box;
}

.dock-plus {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 2px;
  min-height: 48px;
  padding: 4px 0 2px;
  border: 0;
  background: transparent;
  color: #999999;
  font-size: 11px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  touch-action: manipulation;
  -webkit-tap-highlight-color: transparent;
}
.dock-plus-btn {
  width: 54px;
  height: 54px;
  margin-top: -20px;
  border-radius: 50%;
  background: linear-gradient(145deg, #3cb88a 0%, #239B72 55%, #1a7a58 100%);
  color: #fff;
  display: grid;
  place-items: center;
  box-shadow:
    0 6px 16px rgba(35, 155, 114, 0.4),
    0 2px 8px rgba(35, 155, 114, 0.28),
    0 0 0 6px rgba(35, 155, 114, 0.08);
  transition: all 0.2s ease;
}
.dock-plus svg {
  width: 22px;
  height: 22px;
  stroke: currentColor;
  fill: none;
  stroke-width: 2.4;
  stroke-linecap: round;
}
@media (hover: hover) {
  .dock-plus:not(.open):hover .dock-plus-btn {
    transform: scale(1.02);
    box-shadow:
      0 8px 20px rgba(35, 155, 114, 0.48),
      0 2px 8px rgba(35, 155, 114, 0.3),
      0 0 0 8px rgba(35, 155, 114, 0.1);
  }
}
.dock-plus:not(.open):active .dock-plus-btn {
  transform: scale(0.98);
}
.dock-plus.open {
  color: #239B72;
  font-weight: 700;
}
.dock-plus.open .dock-plus-btn {
  background: linear-gradient(145deg, #595959, #262626);
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.22);
  transform: rotate(90deg);
}

.plus-sheet h3 {
  margin: 0 0 4px;
  text-align: center;
  font-size: 17px;
  font-weight: 800;
}
.plus-sub {
  margin: 0 0 14px;
  text-align: center;
  font-size: 12px;
  font-weight: 500;
  color: var(--hx-n-700);
}
.plus-handle {
  width: 36px;
  height: 4px;
  border-radius: 99px;
  background: var(--hx-n-200);
  margin: 6px auto 14px;
}
.plus-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px 6px;
}
.plus-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 8px 4px;
  border: 0;
  border-radius: 14px;
  background: transparent;
  font-family: inherit;
  cursor: pointer;
}
.plus-item em {
  font-style: normal;
  font-size: 12px;
  font-weight: 700;
  color: var(--hx-n-900);
}
.plus-ico {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  display: grid;
  place-items: center;
}
.plus-ic {
  width: 22px;
  height: 22px;
  stroke: currentColor;
  fill: none;
  stroke-width: 1.7;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.plus-ico.t-weight { background: var(--hx-c-weight-bg); color: var(--hx-c-weight); }
.plus-ico.t-bp { background: var(--hx-c-bp-bg); color: var(--hx-c-bp); }
.plus-ico.t-sugar { background: var(--hx-c-sugar-bg); color: var(--hx-c-sugar); }
.plus-ico.t-med { background: var(--hx-c-med-bg); color: var(--hx-c-med); }
.plus-ico.t-diet { background: var(--hx-c-diet-bg); color: var(--hx-c-diet); }
.plus-ico.t-move { background: var(--hx-c-move-bg); color: var(--hx-c-move); }
.plus-ico.t-sleep { background: var(--hx-c-sleep-bg); color: var(--hx-c-sleep); }
.plus-ico.t-mood { background: var(--hx-c-mood-bg); color: var(--hx-c-mood); }
.plus-close {
  display: block;
  width: 100%;
  margin-top: 14px;
  border: 0;
  background: var(--hx-n-100);
  border-radius: 999px;
  padding: 12px;
  min-height: 44px;
  font-size: 14px;
  font-weight: 700;
  color: var(--hx-n-700);
  font-family: inherit;
  cursor: pointer;
}
</style>
