<script setup lang="ts">
/**
 * 今日待办专属任务图标：按标题关键词匹配 10 种形态，
 * 兜底按 category / taskCode 大类；三色轻医疗底色。
 */
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    title?: string | null
    category?: string | null
    taskCode?: string | null
    /** tile：色块底；disc：纯白圆底（健康目标卡） */
    surface?: 'tile' | 'disc'
  }>(),
  { surface: 'tile' },
)

type TaskIconKind =
  | 'walk'
  | 'stretch'
  | 'standup'
  | 'weight'
  | 'water'
  | 'bp'
  | 'glucose'
  | 'sleep'
  | 'diet'
  | 'mood'

type Tone = 'mint' | 'blue' | 'amber'

function resolveKind(title: string, category: string, taskCode: string): TaskIconKind {
  const t = title
  if (/慢走|步行|散步|走路|健走/.test(t)) return 'walk'
  if (/拉伸|呼吸|瑜伽|放松|伸展/.test(t)) return 'stretch'
  if (/久坐|起身|活动一下|站起来/.test(t)) return 'standup'
  if (/体重|称重/.test(t)) return 'weight'
  if (/饮水|喝水/.test(t)) return 'water'
  if (/血压/.test(t)) return 'bp'
  if (/血糖/.test(t)) return 'glucose'
  if (/睡眠|作息/.test(t)) return 'sleep'
  if (/饮食|三餐|加餐|吃饭|用餐|早餐|午餐|晚餐/.test(t)) return 'diet'
  if (/心情|情绪/.test(t)) return 'mood'

  const blob = `${category} ${taskCode}`.toUpperCase()
  if (/WATER|DRINK/.test(blob) || /饮水|喝水/.test(category)) return 'water'
  if (/BP|BLOOD.?PRESSURE|血压/.test(blob) || /血压/.test(category)) return 'bp'
  if (/GLU|SUGAR|血糖/.test(blob) || /血糖/.test(category)) return 'glucose'
  if (/WEIGHT|BMI|体重/.test(blob) || /体重/.test(category)) return 'weight'
  if (/SLEEP|睡眠|作息/.test(blob) || /睡眠/.test(category)) return 'sleep'
  if (/DIET|FOOD|MEAL|饮食/.test(blob) || /饮食/.test(category)) return 'diet'
  if (/MOOD|情绪|心情/.test(blob) || /心情|情绪/.test(category)) return 'mood'
  if (/STRETCH|YOGA|拉伸|呼吸/.test(blob)) return 'stretch'
  if (/SEDENTARY|久坐|起身/.test(blob)) return 'standup'
  if (/WALK|EXERCISE|SPORT|运动/.test(blob) || /运动/.test(category)) return 'walk'
  return 'walk'
}

const kind = computed(() =>
  resolveKind(
    String(props.title || '').trim(),
    String(props.category || '').trim(),
    String(props.taskCode || '').trim(),
  ),
)

const tone = computed<Tone>(() => {
  switch (kind.value) {
    case 'water':
    case 'bp':
    case 'glucose':
    case 'sleep':
      return 'blue'
    case 'diet':
    case 'mood':
      return 'amber'
    default:
      return 'mint'
  }
})

/** 24×24 内联路径，外层统一 stroke 属性 */
const PATHS: Record<TaskIconKind, string> = {
  walk:
    '<circle cx="14.5" cy="5" r="2.2"/><path d="M9.2 21.2l1.6-6.4 2.4 1.2 1.2-2.6 2.2 1.6"/><path d="M8.4 12.2l3.2-2.8 3.6.6"/><path d="M11.6 9.4L9 21"/>',
  stretch:
    '<circle cx="12" cy="6.2" r="2.1"/><path d="M12 8.6v6.2"/><path d="M8.2 21l1.6-6.2h4.4L15.8 21"/><path d="M7.2 11.2c1.4-2.2 2.8-3.4 4.8-3.4s3.4 1.2 4.8 3.4"/><path d="M5.5 9.2c.6-.4 1.4-.6 2.1-.5M18.5 9.2c-.6-.4-1.4-.6-2.1-.5"/>',
  standup:
    '<circle cx="11" cy="12" r="6.2"/><path d="M11 9.2v3.2l2.2 1.4"/><path d="M17.2 7.2v4.2M17.2 7.2l-1.8 1.8M17.2 7.2l1.8 1.8"/>',
  weight:
    '<rect x="4.5" y="5.5" width="15" height="13" rx="3"/><path d="M8.2 9.2h7.6"/><circle cx="12" cy="13.6" r="2.6"/><path d="M12 13.6l1.8-1.5"/><path d="M9.5 19.2h5"/>',
  water:
    '<path d="M7 5.5h10l-1.1 12.2a2.4 2.4 0 01-2.4 2.1H10.5a2.4 2.4 0 01-2.4-2.1z"/><path d="M6.2 5.5h11.6"/><path d="M8.6 12.2c1.2.9 2.2 1.3 3.4 1.3s2.2-.4 3.4-1.3"/>',
  bp:
    '<path d="M12 19.6S5.2 15.2 5.2 10.4A3.8 3.8 0 0112 8.2a3.8 3.8 0 016.8 2.2c0 4.8-6.8 9.2-6.8 9.2z"/><path d="M8.2 12.2h2l1.2-2.2 1.6 4 1.2-1.8H16"/>',
  glucose:
    '<path d="M12 3.6C9.2 7.4 7.2 10.4 7.2 13.2a4.8 4.8 0 009.6 0c0-2.8-2-5.8-4.8-9.6z"/><path d="M12 10.6v5M9.5 13.1h5"/>',
  sleep:
    '<path d="M15.6 4.8A7.2 7.2 0 108.2 18.4 6.2 6.2 0 0115.6 4.8z"/><path d="M17.8 7.2l.4 1.1 1.1.4-1.1.4-.4 1.1-.4-1.1-1.1-.4 1.1-.4z"/><path d="M19.6 11.2l.25.7.7.25-.7.25-.25.7-.25-.7-.7-.25.7-.25z"/>',
  diet:
    '<circle cx="12" cy="13.2" r="6.4"/><path d="M7.2 5.2v3.2c0 1 .6 1.6 1.4 1.6S10 9.4 10 8.4V5.2"/><path d="M8.6 9.8V5.2"/><path d="M15.2 5.2c1.4 0 2.2 1.2 2.2 2.8S16.6 10.6 15.2 10.6V5.2z"/><path d="M15.2 10.6V18"/>',
  mood:
    '<circle cx="12" cy="12" r="8.2"/><path d="M8.6 14.2a4 4 0 006.8 0"/><circle cx="9.2" cy="10.2" r="1" fill="currentColor" stroke="none"/><circle cx="14.8" cy="10.2" r="1" fill="currentColor" stroke="none"/>',
}

const svgInner = computed(() => PATHS[kind.value])
</script>

<template>
  <span
    class="task-ico"
    :class="[`tone-${tone}`, `surface-${surface}`]"
    aria-hidden="true"
  >
    <svg
      class="svg"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      v-html="svgInner"
    />
  </span>
</template>

<style scoped>
.task-ico {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: grid;
  place-items: center;
}
.task-ico.surface-disc {
  border-radius: 50%;
  background: #fff !important;
  box-shadow: 0 2px 8px rgba(16, 42, 67, 0.08);
}
.task-ico.tone-mint {
  background: #eaf7f2;
  color: #239b72;
}
.task-ico.tone-blue {
  background: #ebf4fc;
  color: #3b82f6;
}
.task-ico.tone-amber {
  background: #fef4e8;
  color: #e58e26;
}
.svg {
  width: 20px;
  height: 20px;
  display: block;
}
</style>
