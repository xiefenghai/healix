<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  /** 已转义 HTML（可含 strong） */
  html: string
}>()

/** 仅做版式拆分：首句/加粗作标题，其余作说明；不解析医疗数值 */
const parts = computed(() => {
  const raw = props.html || ''
  const strong = raw.match(/^<strong>(.+?)<\/strong>([\s\S]*)$/i)
  if (strong) {
    const title = strong[1].replace(/<[^>]+>/g, '').trim()
    const body = strong[2].replace(/^<br\s*\/?>/i, '').trim()
    if (title && body) return { title, bodyHtml: body }
  }
  const plain = raw.replace(/<br\s*\/?>/gi, '。').replace(/<[^>]+>/g, '').trim()
  const cut = plain.match(/^(.{2,24}?)[。！？]([\s\S]+)$/)
  if (cut && cut[2].trim().length > 4) {
    return { title: cut[1].trim(), bodyHtml: cut[2].trim() }
  }
  return { title: '', bodyHtml: raw }
})
</script>

<template>
  <section class="concl" aria-label="AI 分析结论">
    <div class="concl-main">
      <span class="ico" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="10" fill="currentColor" opacity="0.15" />
          <path
            d="M7.5 12.2l3 3 6-6.5"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </span>
      <div class="txt">
        <h3 v-if="parts.title" class="t">{{ parts.title }}</h3>
        <div class="d" :class="{ alone: !parts.title }" v-html="parts.bodyHtml" />
      </div>
    </div>
    <span class="deco" aria-hidden="true">
      <svg viewBox="0 0 48 40">
        <rect x="6" y="22" width="6" height="12" rx="1.5" fill="currentColor" opacity="0.25" />
        <rect x="16" y="14" width="6" height="20" rx="1.5" fill="currentColor" opacity="0.35" />
        <rect x="26" y="8" width="6" height="26" rx="1.5" fill="currentColor" opacity="0.45" />
        <path d="M8 28l12-10 8 4 12-12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" opacity="0.5" />
      </svg>
    </span>
  </section>
</template>

<style scoped>
.concl {
  position: relative;
  display: flex;
  align-items: stretch;
  gap: 8px;
  margin: 0 0 14px;
  padding: 12px 12px 12px 10px;
  border-radius: 14px;
  background: var(--as-brand-soft);
  overflow: hidden;
}
.concl-main {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  flex: 1;
}
.ico {
  flex: none;
  width: 22px;
  height: 22px;
  margin-top: 1px;
  color: var(--as-brand);
}
.ico svg {
  display: block;
  width: 100%;
  height: 100%;
}
.txt {
  min-width: 0;
  flex: 1;
}
.t {
  margin: 0 0 4px;
  font-size: 16px;
  font-weight: 800;
  line-height: 1.35;
  color: var(--as-ink);
}
.d {
  font-size: 12px;
  line-height: 1.55;
  color: var(--as-muted);
  font-weight: 500;
}
.d.alone {
  font-size: 14px;
  font-weight: 700;
  color: var(--as-ink);
  line-height: 1.5;
}
.d :deep(strong) {
  font-weight: 800;
  color: var(--as-brand-deep);
}
.deco {
  flex: none;
  align-self: center;
  width: 44px;
  height: 36px;
  color: var(--as-brand);
  opacity: 0.85;
}
.deco svg {
  display: block;
  width: 100%;
  height: 100%;
}
</style>
