<script setup lang="ts">
import { ref } from 'vue'
import { showConfirmDialog, showToast } from 'vant'
import { checkMedia, formatSize, MEDIA_ACCEPT, uploadMedia } from './media'

const props = defineProps<{ scope: string; disabled?: boolean }>()
const emit = defineEmits<{ busy: [value: boolean]; uploaded: [fileId: string, scope: string] }>()
const input = ref<HTMLInputElement | null>(null)

async function onPick(e: Event) {
  const el = e.target as HTMLInputElement
  const file = el.files?.[0]
  el.value = ''
  if (!file) return
  const problem = checkMedia(file)
  if (problem) {
    showToast(problem)
    return
  }
  const scope = props.scope
  try {
    await showConfirmDialog({ title: '发送这个文件？', message: `${file.name}（${formatSize(file.size)}）`, confirmButtonText: '发送' })
  } catch {
    return
  }
  emit('busy', true)
  try {
    const media = await uploadMedia(file, scope)
    emit('uploaded', media.fileId, scope)
  } catch (err) {
    emit('busy', false)
    showToast(err instanceof Error ? err.message : '上传失败')
  }
}
</script>

<template>
  <input ref="input" type="file" hidden :accept="MEDIA_ACCEPT" @change="onPick" />
  <button type="button" class="attach" :disabled="disabled" aria-label="发送图片或报告" title="发送图片或报告" @click="input?.click()">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
      <rect x="3" y="4" width="18" height="16" rx="3" />
      <circle cx="8.5" cy="9.5" r="1.5" />
      <path d="m21 15-4.5-4.5L7 20" />
    </svg>
  </button>
</template>

<style scoped>
.attach {
  display: grid;
  flex: none;
  place-items: center;
  align-self: center;
  width: 36px;
  height: 36px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: #f1f5f9;
  color: #475569;
  cursor: pointer;
}
.attach:disabled {
  opacity: 0.5;
}
svg {
  width: 19px;
  height: 19px;
}
</style>
