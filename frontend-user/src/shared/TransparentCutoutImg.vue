<script setup lang="ts">
/**
 * 离屏 Canvas 去白底：将近白像素透明化，并按内容裁切后输出 PNG dataURL。
 * mode=figure 输出全身/半身透明图；mode=avatar 输出面部正方形裁切。
 */
import { onMounted, onUnmounted, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    src: string
    alt?: string
    /** figure：插画；avatar：圆形头像用的头部特写 */
    mode?: 'figure' | 'avatar'
    /** RGB 均大于该阈值视为白底 */
    threshold?: number
    imgClass?: string
  }>(),
  {
    alt: '',
    mode: 'figure',
    threshold: 240,
    imgClass: '',
  },
)

const outSrc = ref('')
const failed = ref(false)
let seq = 0

const cache = new Map<string, string>()

function cacheKey(src: string, mode: string, threshold: number) {
  return `${mode}|${threshold}|${src}`
}

function loadImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.decoding = 'async'
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('img load failed'))
    img.src = url
  })
}

/** 将近白像素透明化，边缘按白度羽化 */
function knockOutWhite(data: Uint8ClampedArray, threshold: number) {
  const soft = Math.max(8, Math.min(24, Math.round((255 - threshold) * 0.8) || 15))
  for (let i = 0; i < data.length; i += 4) {
    const r = data[i]
    const g = data[i + 1]
    const b = data[i + 2]
    const a = data[i + 3]
    if (a === 0) continue
    const m = Math.min(r, g, b)
    if (m > threshold) {
      data[i + 3] = 0
      continue
    }
    // 接近阈值的像素做 alpha 羽化，避免锯齿硬边
    if (m > threshold - soft) {
      const t = (m - (threshold - soft)) / soft
      data[i + 3] = Math.round(a * (1 - t))
    }
  }
}

function opaqueBounds(data: Uint8ClampedArray, w: number, h: number, minA = 12) {
  let minX = w
  let minY = h
  let maxX = -1
  let maxY = -1
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (data[(y * w + x) * 4 + 3] > minA) {
        if (x < minX) minX = x
        if (y < minY) minY = y
        if (x > maxX) maxX = x
        if (y > maxY) maxY = y
      }
    }
  }
  if (maxX < minX || maxY < minY) return null
  return { minX, minY, maxX, maxY }
}

async function process(src: string, mode: 'figure' | 'avatar', threshold: number) {
  const key = cacheKey(src, mode, threshold)
  const hit = cache.get(key)
  if (hit) return hit

  const img = await loadImage(src)
  const maxSide = 900
  const scale = Math.min(1, maxSide / Math.max(img.naturalWidth, img.naturalHeight))
  const w = Math.max(1, Math.round(img.naturalWidth * scale))
  const h = Math.max(1, Math.round(img.naturalHeight * scale))

  const canvas = document.createElement('canvas')
  canvas.width = w
  canvas.height = h
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) throw new Error('canvas unsupported')
  ctx.drawImage(img, 0, 0, w, h)
  const imageData = ctx.getImageData(0, 0, w, h)
  knockOutWhite(imageData.data, threshold)
  ctx.putImageData(imageData, 0, 0)

  const box = opaqueBounds(imageData.data, w, h)
  if (!box) {
    const raw = canvas.toDataURL('image/png')
    cache.set(key, raw)
    return raw
  }

  const pad = Math.round(Math.min(w, h) * 0.02)
  let sx = Math.max(0, box.minX - pad)
  let sy = Math.max(0, box.minY - pad)
  let sw = Math.min(w - sx, box.maxX - box.minX + 1 + pad * 2)
  let sh = Math.min(h - sy, box.maxY - box.minY + 1 + pad * 2)

  if (mode === 'avatar') {
    // 人物头部通常在内容框上半部偏中；取正方形聚焦面部
    const side = Math.min(sw, Math.round(sh * 0.62))
    const cx = sx + sw * 0.52
    const cy = sy + sh * 0.28
    sx = Math.max(0, Math.round(cx - side / 2))
    sy = Math.max(0, Math.round(cy - side / 2))
    sw = Math.min(side, w - sx)
    sh = Math.min(side, h - sy)
    const square = Math.min(sw, sh)
    sw = square
    sh = square
  }

  const out = document.createElement('canvas')
  out.width = sw
  out.height = sh
  const octx = out.getContext('2d')
  if (!octx) throw new Error('canvas unsupported')
  octx.clearRect(0, 0, sw, sh)
  octx.drawImage(canvas, sx, sy, sw, sh, 0, 0, sw, sh)
  const dataUrl = out.toDataURL('image/png')
  cache.set(key, dataUrl)
  return dataUrl
}

async function run() {
  const my = ++seq
  failed.value = false
  if (!props.src) {
    outSrc.value = ''
    return
  }
  try {
    const url = await process(props.src, props.mode, props.threshold)
    if (my !== seq) return
    outSrc.value = url
  } catch {
    if (my !== seq) return
    failed.value = true
    outSrc.value = props.src
  }
}

watch(
  () => [props.src, props.mode, props.threshold] as const,
  () => {
    void run()
  },
)

onMounted(() => {
  void run()
})

onUnmounted(() => {
  seq += 1
})
</script>

<template>
  <img
    v-if="outSrc || failed"
    :src="outSrc || src"
    :alt="alt"
    :class="['cutout-img', imgClass]"
    draggable="false"
  />
</template>

<style scoped>
.cutout-img {
  display: block;
  background: transparent;
  border: 0;
  box-shadow: none;
  /* 去白底前避免闪白底：透明占位 */
  image-rendering: auto;
}
</style>
