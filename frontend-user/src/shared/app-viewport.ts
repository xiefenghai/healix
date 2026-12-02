/**
 * 微信 / iOS WKWebView 视口同步。
 *
 * 策略：
 * 1. --hx-app-height 始终跟 visualViewport.height（键盘弹出时自然变矮）
 * 2. --hx-vv-top 跟 visualViewport.offsetTop；壳层 translateY 对齐可见区，
 *    避免 iOS 聚焦输入时把整页「顶飞」
 * 3. --hx-keyboard-inset / getKeyboardInset：供隐藏 Dock 等 UI；
 *    采用 vv 钉住后，聊天页不必再额外 padding-bottom，否则会双重压缩
 */
const HEIGHT_VAR = '--hx-app-height'
const VV_TOP_VAR = '--hx-vv-top'
const KEYBOARD_VAR = '--hx-keyboard-inset'

let lastStableHeight = 0
let keyboardInset = 0
const keyboardListeners = new Set<() => void>()

function notifyKeyboard() {
  keyboardListeners.forEach((fn) => {
    try {
      fn()
    } catch {
      /* ignore */
    }
  })
}

export function getKeyboardInset() {
  return keyboardInset
}

export function onKeyboardInsetChange(cb: () => void) {
  keyboardListeners.add(cb)
  return () => keyboardListeners.delete(cb)
}

export function syncAppViewportHeight() {
  const vv = window.visualViewport
  const layoutH = Math.round(window.innerHeight)
  const visualH = Math.round(vv?.height ?? layoutH)
  const offsetTop = Math.round(vv?.offsetTop ?? 0)

  const h = Math.max(1, visualH || layoutH)
  document.documentElement.style.setProperty(HEIGHT_VAR, `${h}px`)
  document.documentElement.style.setProperty(VV_TOP_VAR, `${Math.max(0, offsetTop)}px`)

  // 无键盘时记住稳定可视高度；高度回升时同步抬高基线，避免误判「键盘常开」
  if (offsetTop <= 2 && (lastStableHeight <= 0 || h >= lastStableHeight - 24)) {
    lastStableHeight = h
  }

  const shrunk = lastStableHeight > 0 ? Math.max(0, lastStableHeight - visualH) : Math.max(0, layoutH - visualH)
  const insetByLayout = Math.max(0, layoutH - visualH - offsetTop)
  // 仅当 vv 上移或明显收缩时视为键盘；纯 layout 抖动（切页/底栏显隐）不单独触发
  const keyboardOpen = offsetTop > 20 || (shrunk > 120 && insetByLayout > 80)

  // 供 Dock 隐藏；钉住 vv 后聊天页不再用此值垫底（避免双重压缩）
  const nextInset = keyboardOpen ? Math.max(shrunk, insetByLayout, offsetTop > 20 ? lastStableHeight - visualH : 0) : 0
  const safeInset = Math.max(0, nextInset)

  if (safeInset !== keyboardInset) {
    keyboardInset = safeInset
    document.documentElement.style.setProperty(KEYBOARD_VAR, `${keyboardInset}px`)
    notifyKeyboard()
  } else if (!document.documentElement.style.getPropertyValue(KEYBOARD_VAR)) {
    document.documentElement.style.setProperty(KEYBOARD_VAR, '0px')
  }
}

/** 从无底栏页回到 Tab 页时重置基线，避免 shrunk 误判把 Dock 永久藏掉 */
export function resetAppViewportBaseline() {
  lastStableHeight = 0
  keyboardInset = 0
  document.documentElement.style.setProperty(KEYBOARD_VAR, '0px')
  notifyKeyboard()
  syncAppViewportHeight()
  window.requestAnimationFrame(() => syncAppViewportHeight())
  window.setTimeout(() => syncAppViewportHeight(), 50)
  window.setTimeout(() => syncAppViewportHeight(), 200)
}

/** 输入框聚焦后多拍几次，等键盘动画结束再对齐 */
export function bumpViewportAfterKeyboard() {
  syncAppViewportHeight()
  window.requestAnimationFrame(() => syncAppViewportHeight())
  window.setTimeout(() => syncAppViewportHeight(), 50)
  window.setTimeout(() => syncAppViewportHeight(), 180)
  window.setTimeout(() => syncAppViewportHeight(), 360)
}

export function startAppViewportWatch() {
  syncAppViewportHeight()
  const onChange = () => syncAppViewportHeight()
  window.addEventListener('resize', onChange)
  window.addEventListener('orientationchange', onChange)
  window.addEventListener('pageshow', onChange)
  window.visualViewport?.addEventListener('resize', onChange)
  window.visualViewport?.addEventListener('scroll', onChange)
  window.setTimeout(onChange, 50)
  window.setTimeout(onChange, 300)

  return () => {
    window.removeEventListener('resize', onChange)
    window.removeEventListener('orientationchange', onChange)
    window.removeEventListener('pageshow', onChange)
    window.visualViewport?.removeEventListener('resize', onChange)
    window.visualViewport?.removeEventListener('scroll', onChange)
  }
}
