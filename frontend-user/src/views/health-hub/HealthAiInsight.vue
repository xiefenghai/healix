<script setup lang="ts">
defineProps<{
  text: string
}>()

const emit = defineEmits<{ (e: 'detail'): void }>()
</script>

<template>
  <section class="sec" aria-label="Healix AI 健康洞察">
    <button type="button" class="card" @click="emit('detail')">
      <span class="ico" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="9" fill="currentColor" opacity="0.12" />
          <path
            d="M9 18h6M10 21h4M12 3a6 6 0 00-3.5 10.9c.6.5 1 1.2 1 2.1h5c0-.9.4-1.6 1-2.1A6 6 0 0012 3z"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            stroke-linecap="round"
          />
        </svg>
      </span>
      <div class="txt">
        <p class="k">Healix AI 健康洞察</p>
        <p class="d">{{ text }}</p>
      </div>
      <span class="link">查看详情 ›</span>
    </button>
  </section>
</template>

<style scoped>
.sec {
  margin: 0 0 18px;
}
.card {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 14px;
  border-radius: 16px;
  border: 1px solid rgba(35, 155, 114, 0.18);
  background: linear-gradient(135deg, #e8f7f1, #f4fbf8);
  text-align: left;
  cursor: pointer;
}
.ico {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  background: #fff;
  color: #239b72;
}
.ico svg {
  width: 20px;
  height: 20px;
}
.txt {
  min-width: 0;
  flex: 1;
}
.k {
  margin: 0 0 4px;
  font-size: 12px;
  font-weight: 800;
  color: #1b7a5a;
}
.d {
  margin: 0;
  font-size: 13px;
  line-height: 1.5;
  color: #3d4f5f;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.link {
  flex: none;
  align-self: center;
  font-size: 12px;
  font-weight: 700;
  color: #239b72;
  white-space: nowrap;
}
</style>
