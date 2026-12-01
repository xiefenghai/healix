<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  /** 事实原文 HTML，不做数值拆解 */
  html: string
}>()

type IconKind = 'weight' | 'bp' | 'glucose' | 'med' | 'generic'

/** 仅用于装饰图标，不生成状态/目标/数值字段 */
const kind = computed((): IconKind => {
  const t = (props.html || '').replace(/<[^>]+>/g, '')
  if (/体重|BMI|\bkg\b/i.test(t)) return 'weight'
  if (/血压|收缩压|舒张压|mmHg/i.test(t)) return 'bp'
  if (/血糖|mmol/i.test(t)) return 'glucose'
  if (/用药|服药|药物/i.test(t)) return 'med'
  return 'generic'
})
</script>

<template>
  <article class="item">
    <span class="ico" :class="kind" aria-hidden="true">
      <!-- weight -->
      <svg v-if="kind === 'weight'" viewBox="0 0 24 24">
        <rect x="5" y="7" width="14" height="12" rx="3" fill="none" stroke="currentColor" stroke-width="1.7" />
        <circle cx="12" cy="13" r="2.2" fill="currentColor" />
      </svg>
      <!-- bp -->
      <svg v-else-if="kind === 'bp'" viewBox="0 0 24 24">
        <path d="M7 10V8a5 5 0 0110 0v2" fill="none" stroke="currentColor" stroke-width="1.7" />
        <rect x="5" y="10" width="14" height="9" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.7" />
        <path d="M9 14.5h6" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
      </svg>
      <!-- glucose -->
      <svg v-else-if="kind === 'glucose'" viewBox="0 0 24 24">
        <path
          d="M12 4.2C9.4 7.6 7.6 10 7.6 12.6a4.4 4.4 0 108.8 0c0-2.6-1.8-5-4.4-8.4z"
          fill="currentColor"
        />
      </svg>
      <!-- med -->
      <svg v-else-if="kind === 'med'" viewBox="0 0 24 24">
        <rect x="4" y="9" width="16" height="6" rx="3" fill="currentColor" />
        <path d="M12 9v6" stroke="#fff" stroke-width="1.6" />
      </svg>
      <svg v-else viewBox="0 0 24 24">
        <circle cx="12" cy="12" r="8" fill="none" stroke="currentColor" stroke-width="1.7" />
        <path d="M12 8v5" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" />
        <circle cx="12" cy="15.8" r="1" fill="currentColor" />
      </svg>
    </span>
    <div class="body" v-html="html" />
  </article>
</template>

<style scoped>
.item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  padding: 10px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid var(--as-line);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.ico {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: grid;
  place-items: center;
  background: var(--as-brand-soft);
  color: var(--as-brand);
}
.ico.bp {
  background: var(--as-accent-soft);
  color: var(--as-accent);
}
.ico.glucose {
  background: #fff4e8;
  color: #e58e26;
}
.ico.med {
  background: #f2ecff;
  color: #7c3aed;
}
.ico svg {
  width: 16px;
  height: 16px;
}
.body {
  min-width: 0;
  flex: 1;
  font-size: 12px;
  line-height: 1.5;
  color: var(--as-ink);
  word-break: break-word;
}
.body :deep(strong) {
  display: inline;
  font-size: 13px;
  font-weight: 800;
  color: var(--as-ink);
}
</style>
