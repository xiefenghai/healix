<script setup lang="ts">
/**
 * 健康助手专属形象：双耳 3D 机器人（去白底圆形头像）。
 * 与首页就诊人角色插画刻意区分，避免混淆。
 */
import aiAssistantAvatar from '../../assets/images/ai-assistant-avatar.jpg'
import TransparentCutoutImg from '../TransparentCutoutImg.vue'
</script>

<template>
  <span class="mark" aria-hidden="true">
    <TransparentCutoutImg
      :src="aiAssistantAvatar"
      mode="avatar"
      img-class="face-img"
    />
  </span>
</template>

<style scoped>
.mark {
  display: grid;
  place-items: center;
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  overflow: hidden;
  background: #e6f5ef;
  box-shadow: 0 4px 12px rgba(16, 42, 67, 0.12);
}
.mark :deep(.face-img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 30%;
  display: block;
  background: transparent;
}
</style>
