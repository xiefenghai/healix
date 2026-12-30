<script setup lang="ts">
import { formatSize, type MediaKind } from '../../shared/media'

export interface PendingFile {
  key: string
  file: File
  kind: MediaKind
  preview: string
  /** 已上传但消息未发出时保留，重试不再重复上传 */
  fileId?: string
}

defineProps<{ files: PendingFile[]; busy?: boolean }>()
defineEmits<{ remove: [key: string] }>()
</script>

<template>
  <ul v-if="files.length" class="pending" aria-label="待发送的附件">
    <li v-for="f in files" :key="f.key" :title="f.file.name">
      <img v-if="f.preview" :src="f.preview" alt="" />
      <span v-else class="tag">{{ f.kind === 'PDF' ? 'PDF' : 'MP4' }}</span>
      <span class="info">
        <span class="name">{{ f.file.name }}</span>
        <span class="size">{{ formatSize(f.file.size) }}</span>
      </span>
      <button type="button" :disabled="busy" :aria-label="`移除 ${f.file.name}`" @click="$emit('remove', f.key)">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true">
          <path d="M6 6l12 12M18 6 6 18" />
        </svg>
      </button>
    </li>
  </ul>
</template>

<style scoped>
.pending {
  display: flex;
  gap: 8px;
  margin: 0;
  padding: 10px 12px 0;
  overflow-x: auto;
  list-style: none;
}

li {
  display: flex;
  flex: none;
  align-items: center;
  gap: 8px;
  max-width: 210px;
  padding: 4px 6px 4px 4px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
}

img,
.tag {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 7px;
  object-fit: cover;
}

.tag {
  display: grid;
  place-items: center;
  background: #e8eef6;
  color: #475569;
  font-size: 10.5px;
  font-weight: 600;
}

.info {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.name {
  overflow: hidden;
  color: #1e293b;
  font-size: 12.5px;
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.size {
  color: #64748b;
  font-size: 11.5px;
  line-height: 16px;
}

button {
  display: grid;
  flex: none;
  place-items: center;
  width: 22px;
  height: 22px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: none;
  color: #64748b;
  cursor: pointer;
}

button:hover:not(:disabled) {
  background: #e2e8f0;
  color: #1e293b;
}

button:disabled {
  opacity: 0.4;
  cursor: default;
}

svg {
  width: 13px;
  height: 13px;
}
</style>
