<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { formatSize, refreshMedia, releaseMediaUrl, resolveMediaUrl, type MediaFile } from '../../shared/media'

const props = defineProps<{ media: MediaFile }>()

let current = props.media
let expiresAt = expiry(current)
let disposed = false
let retried = false
const src = ref('')
const failed = ref(!props.media.url)
const opening = ref(false)
const viewer = ref(false)

function expiry(m: MediaFile) {
  // 提前一分钟视为过期
  return Date.now() + Math.max(0, (m.expiresIn || 0) - 60) * 1000
}

async function renew() {
  current = await refreshMedia(current.fileId)
  expiresAt = expiry(current)
}

async function load(force = false) {
  if (force || (!current.authRequired && Date.now() >= expiresAt)) await renew()
  const url = await resolveMediaUrl(current)
  if (disposed) {
    releaseMediaUrl(url)
    return ''
  }
  releaseMediaUrl(src.value)
  src.value = url
  failed.value = false
  return url
}

async function loadInline(force = false) {
  failed.value = false
  try {
    await load(force)
  } catch {
    failed.value = true
  }
}

function onError() {
  if (retried || current.authRequired) {
    failed.value = true
    return
  }
  retried = true
  void loadInline(true)
}

async function preview() {
  if (!current.authRequired && Date.now() >= expiresAt) await loadInline(true)
  if (!failed.value && src.value) viewer.value = true
}

async function openFile() {
  if (opening.value) return
  if (!current.authRequired && current.url && Date.now() < expiresAt) {
    window.open(current.url, '_blank', 'noopener')
    return
  }
  if (src.value.startsWith('blob:')) {
    window.open(src.value, '_blank')
    return
  }
  // 先同步开窗，避免等待后被浏览器拦截
  const win = window.open('', '_blank')
  opening.value = true
  try {
    const url = await load()
    if (!url) {
      win?.close()
      return
    }
    if (win) {
      win.opener = null
      win.location.href = url
    } else {
      ElMessage.warning('浏览器拦截了新窗口，请再点一次')
    }
  } catch (e) {
    win?.close()
    ElMessage.error(e instanceof Error ? e.message : '文件打开失败')
  } finally {
    opening.value = false
  }
}

onMounted(() => {
  if (!failed.value && props.media.kind !== 'PDF') void loadInline()
})

onBeforeUnmount(() => {
  disposed = true
  releaseMediaUrl(src.value)
})
</script>

<template>
  <div v-if="media.kind === 'IMAGE'" class="att-image">
    <button v-if="failed" type="button" class="att-state" :disabled="!media.url" @click="retried = false; loadInline(true)">
      {{ media.url ? '加载失败，点击重试' : '图片无法显示' }}
    </button>
    <button v-else-if="src" type="button" class="att-thumb" :aria-label="`放大查看 ${media.name}`" @click="preview">
      <img :src="src" :alt="media.name" @error="onError" />
    </button>
    <span v-else class="att-state">图片加载中…</span>
    <el-image-viewer v-if="viewer" :url-list="[src]" teleported hide-on-click-modal @close="viewer = false" />
  </div>

  <div v-else-if="media.kind === 'VIDEO'" class="att-video">
    <button v-if="failed" type="button" class="att-state" :disabled="!media.url" @click="retried = false; loadInline(true)">
      {{ media.url ? '加载失败，点击重试' : '视频无法播放' }}
    </button>
    <video v-else-if="src" :src="src" controls preload="metadata" :aria-label="media.name" @error="onError" />
    <span v-else class="att-state">视频加载中…</span>
  </div>

  <button v-else type="button" class="att-file" :disabled="!media.url" :aria-busy="opening" @click="openFile">
    <span class="att-icon" aria-hidden="true">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
        <path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z" />
        <path d="M14 3v5h5M9 13h6M9 17h4" />
      </svg>
    </span>
    <span class="att-info">
      <span class="att-name">{{ media.name }}</span>
      <span class="att-meta">{{ !media.url ? '文件无法打开' : opening ? '正在打开…' : `PDF · ${formatSize(media.size)}` }}</span>
    </span>
  </button>
</template>

<style scoped>
.att-image,
.att-video {
  display: grid;
  place-items: center;
  box-sizing: border-box;
  max-width: 100%;
  overflow: hidden;
  border: 1px solid #e6edf7;
  border-radius: 14px;
  background: #eef2f7;
}

.att-image {
  width: 200px;
  height: 180px;
}

.att-video {
  width: 280px;
  height: 180px;
}

.att-video video {
  width: 100%;
  height: 178px;
  background: #0f172a;
  object-fit: contain;
}

.att-thumb {
  display: block;
  width: 100%;
  height: 178px;
  padding: 0;
  border: 0;
  background: none;
  cursor: zoom-in;
}

.att-thumb img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.att-thumb:focus-visible,
.att-file:focus-visible {
  outline: 2px solid #3b82f6;
  outline-offset: -2px;
}

.att-state {
  padding: 8px;
  border: 0;
  background: none;
  color: #64748b;
  font-size: 12.5px;
}

button.att-state:not(:disabled) {
  color: #2563eb;
  cursor: pointer;
}

.att-file {
  display: flex;
  align-items: center;
  gap: 10px;
  box-sizing: border-box;
  width: 260px;
  max-width: 100%;
  padding: 10px 14px 10px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 14px;
  background: #fff;
  color: #1e293b;
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.att-file:hover:not(:disabled) {
  border-color: #bfdbfe;
  background: #f8fbff;
}

.att-file:disabled {
  cursor: default;
  opacity: 0.7;
}

.att-icon {
  display: grid;
  flex: none;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: #fef2f2;
  color: #dc4a4a;
}

.att-icon svg {
  width: 20px;
  height: 20px;
}

.att-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.att-name {
  overflow: hidden;
  font-size: 13.5px;
  font-weight: 500;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.att-meta {
  color: #64748b;
  font-size: 12px;
  line-height: 16px;
  font-variant-numeric: tabular-nums;
}
</style>
