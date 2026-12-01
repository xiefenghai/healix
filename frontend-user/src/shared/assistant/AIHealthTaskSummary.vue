<script setup lang="ts">
defineProps<{
  title: string
  /** 已转义 HTML */
  bodyHtml: string
}>()
</script>

<template>
  <section class="task" aria-label="今日执行情况">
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
      <h3 class="t">{{ title }}</h3>
      <div class="d" v-html="bodyHtml" />
    </div>
  </section>
</template>

<style scoped>
.task {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 0 12px;
  padding: 12px;
  border-radius: 14px;
  background: #e8f7f4;
  color: var(--as-brand-deep);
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
  font-size: 14px;
  font-weight: 800;
  color: var(--as-ink);
}
.d {
  font-size: 13px;
  line-height: 1.55;
  color: var(--as-muted);
}
.d :deep(strong) {
  font-size: 18px;
  font-weight: 800;
  color: var(--as-brand-deep);
}
</style>
