<script setup lang="ts">
/** 保留「拿报告清单」双耳机器人（自带淡蓝天空），不做 Canvas 去白底 */
import aiHeroRobot from '@/assets/images/ai-hero-robot.png'

defineProps<{
  name?: string
  greeting?: string
  title?: string
}>()
</script>

<template>
  <section class="welcome" aria-label="健康助手">
    <div class="tx">
      <h1>
        <span>Hi, 我是您的</span>
        <span>AI 健康助手</span>
      </h1>
      <p class="greet">
        <span>随时为您解答健康问题，</span>
        <span>陪伴您的健康之旅 💚</span>
      </p>
    </div>
    <div class="hero-art" aria-hidden="true">
      <img class="hero-robot" :src="aiHeroRobot" alt="" draggable="false" />
    </div>
  </section>
</template>

<style scoped>
.welcome {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: flex-end;
  min-height: 178px;
  margin: 0;
  padding: 8px var(--as-gutter) 32px;
  overflow: visible;
  background: transparent;
}
.tx {
  position: relative;
  z-index: 3;
  flex: 1;
  min-width: 0;
  max-width: 52%;
  padding-bottom: 22px;
}
h1 {
  margin: 0;
  display: flex;
  flex-direction: column;
  font-size: 22px;
  font-weight: 800;
  line-height: 1.35;
  color: #102a43;
  letter-spacing: -0.02em;
}
.greet {
  margin: 10px 0 0;
  display: flex;
  flex-direction: column;
  font-size: 13px;
  line-height: 1.55;
  color: #52606d;
}
.hero-art {
  position: absolute;
  right: 6px;
  bottom: 16px;
  width: 168px;
  height: 148px;
  pointer-events: none;
  z-index: 2;
  background: transparent;
  border: 0;
  box-shadow: none;
  /* 上 / 左羽化；底部 92% 起才渐隐，避免双手与报告被虚掉 */
  -webkit-mask-image:
    linear-gradient(to right, transparent 0%, #000 12%, #000 100%),
    linear-gradient(to bottom, transparent 0%, #000 10%, #000 92%, transparent 100%);
  -webkit-mask-composite: source-in;
  mask-image:
    linear-gradient(to right, transparent 0%, #000 12%, #000 100%),
    linear-gradient(to bottom, transparent 0%, #000 10%, #000 92%, transparent 100%);
  mask-composite: intersect;
}
.hero-robot {
  display: block;
  width: 100%;
  height: 100%;
  /* cover 裁切左右风景，纵向完整保留头→双手报告 */
  object-fit: cover;
  object-position: 72% 50%;
  background: transparent;
  border: 0;
  box-shadow: none;
}
</style>
