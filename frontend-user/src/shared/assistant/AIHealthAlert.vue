<script setup lang="ts">
defineProps<{
  title: string
  /** 已转义 HTML */
  bodyHtml: string
}>()
</script>

<template>
  <section class="alert" aria-label="需要留意的变化">
    <span class="ico" aria-hidden="true">
      <svg viewBox="0 0 24 24">
        <path
          d="M12 4.2L21 19.5H3L12 4.2z"
          fill="currentColor"
          opacity="0.2"
        />
        <path
          d="M12 9v5.2M12 16.8h.01"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
          stroke-linecap="round"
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
.alert {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 0 12px;
  padding: 12px;
  border-radius: 14px;
  background: var(--as-warn-soft);
  color: var(--as-warn-text);
}
.ico {
  flex: none;
  width: 22px;
  height: 22px;
  margin-top: 1px;
  color: var(--as-warn);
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
  color: var(--as-warn-text);
}
.d {
  font-size: 12px;
  line-height: 1.55;
  color: #8a5c00;
  opacity: 0.92;
}
.d :deep(strong) {
  font-weight: 800;
}
</style>
