<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  /** bar = 自用横条；ring = 服务态圆环 */
  variant: 'bar' | 'ring'
  title: string
  targetLabel?: string
  /** null = 监测中，不画假进度 */
  pct: number | null
  pctLabel: string
  remainLabel?: string
}>()

const emit = defineEmits<{ (e: 'detail'): void }>()

const ring = computed(() => {
  const r = 28
  const c = 2 * Math.PI * r
  const p = props.pct == null ? 0 : Math.min(100, Math.max(0, props.pct))
  return {
    c,
    dash: props.pct == null ? 0 : (p / 100) * c,
    gap: c,
  }
})
</script>

<template>
  <section class="sec">
    <div class="sec-hd">
      <h2>健康管理</h2>
      <button type="button" class="link" @click="emit('detail')">查看方案 ›</button>
    </div>

    <button type="button" class="card" :class="variant" @click="emit('detail')">
      <template v-if="variant === 'ring'">
        <div class="ring-wrap" aria-hidden="true">
          <svg viewBox="0 0 72 72">
            <circle cx="36" cy="36" r="28" fill="none" stroke="#e8f2ec" stroke-width="7" />
            <circle
              cx="36"
              cy="36"
              r="28"
              fill="none"
              stroke="#239b72"
              stroke-width="7"
              stroke-linecap="round"
              :stroke-dasharray="`${ring.dash} ${ring.gap}`"
              transform="rotate(-90 36 36)"
            />
          </svg>
          <span class="ring-txt">{{ pctLabel }}</span>
        </div>
        <div class="body">
          <p class="k">当前健康管理方案</p>
          <p class="t">{{ title }}</p>
          <p class="s">
            <template v-if="pct != null">执行进度 {{ pctLabel }} · {{ remainLabel }}</template>
            <template v-else>执行进度 {{ pctLabel }}</template>
          </p>
        </div>
      </template>

      <template v-else>
        <span class="ico" aria-hidden="true">
          <svg viewBox="0 0 24 24">
            <path
              d="M4 12h3l2-5 3 10 2-5h6"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <div class="body">
          <p class="k">当前健康管理方案</p>
          <p class="t">{{ title }}</p>
          <p v-if="targetLabel" class="target">{{ targetLabel }}</p>
          <div class="bar-row">
            <span class="bar-lab">执行进度</span>
            <span class="bar-pct">{{ pctLabel }}</span>
          </div>
          <div class="bar" role="progressbar" :aria-valuenow="pct ?? undefined" aria-valuemin="0" aria-valuemax="100">
            <i :style="{ width: pct == null ? '0%' : `${pct}%` }" />
          </div>
        </div>
      </template>
    </button>
  </section>
</template>

<style scoped>
.sec {
  margin: 0 0 18px;
}
.sec-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 0 10px;
}
.sec-hd h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 800;
  color: #1f2a37;
}
.link {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 13px;
  font-weight: 600;
  color: #239b72;
  cursor: pointer;
}
.card {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 14px;
  border: 1px solid #e6eef5;
  border-radius: 16px;
  background: #fff;
  text-align: left;
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.ico {
  flex: none;
  width: 48px;
  height: 48px;
  border-radius: 14px;
  display: grid;
  place-items: center;
  background: #e8f7f1;
  color: #239b72;
}
.ico svg {
  width: 24px;
  height: 24px;
}
.body {
  min-width: 0;
  flex: 1;
}
.k {
  margin: 0 0 2px;
  font-size: 12px;
  color: #627d98;
  font-weight: 600;
}
.t {
  margin: 0 0 6px;
  font-size: 16px;
  font-weight: 800;
  color: #1f2a37;
}
.target {
  margin: 0 0 8px;
  font-size: 12px;
  color: #627d98;
}
.bar-row {
  display: flex;
  justify-content: space-between;
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 700;
  color: #3d4f5f;
}
.bar-pct {
  color: #239b72;
}
.bar {
  height: 8px;
  border-radius: 999px;
  background: #e8f2ec;
  overflow: hidden;
}
.bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: #239b72;
}
.ring-wrap {
  position: relative;
  flex: none;
  width: 72px;
  height: 72px;
}
.ring-wrap svg {
  display: block;
  width: 100%;
  height: 100%;
}
.ring-txt {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  font-size: 14px;
  font-weight: 800;
  color: #1b7a5a;
}
.s {
  margin: 0;
  font-size: 12px;
  color: #627d98;
  line-height: 1.4;
}
</style>
