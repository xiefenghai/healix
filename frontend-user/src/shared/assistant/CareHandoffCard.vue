<script setup lang="ts">
import { computed } from 'vue'
import coachAvatar from '../../assets/avatars/healix-coach-default.png'
import type { AssistantServiceEntry } from './assistant-api'

const props = defineProps<{
  service: AssistantServiceEntry | null
  /** 当前是否在管；null = 未知，此时不渲染（避免把自用用户展示成有健管师） */
  inCare: boolean | null
  status: 'loading' | 'ready' | 'error'
  contacting?: boolean
}>()

const emit = defineEmits<{ (e: 'contact'): void; (e: 'join'): void }>()

const mode = computed<'care' | 'free' | 'none'>(() => {
  if (props.status === 'loading') return 'none'
  if (props.inCare === null) return 'none'
  if (props.service?.handoff === 'NONE') return 'none'
  return props.inCare ? 'care' : 'free'
})

const careName = computed(() => props.service?.staffName?.trim() || '健康管理团队')
const careSub = computed(() => {
  const parts = [props.service?.staffTitle, props.service?.orgName].filter((x) => !!x?.trim())
  return parts.length ? parts.join(' · ') : '专属健康管理服务'
})
const unread = computed(() => props.service?.unreadCount ?? 0)
const careCta = computed(() => props.service?.ctaLabel?.trim() || '联系健管师')
</script>

<template>
  <section v-if="status === 'loading'" class="card skel" aria-busy="true" aria-label="加载中">
    <i class="as-skel a" />
    <div class="m"><i class="as-skel b" /><i class="as-skel c" /></div>
  </section>

  <section v-else-if="mode === 'care'" class="card" aria-label="专属服务">
    <div class="row">
      <img class="avatar" :src="coachAvatar" alt="" />
      <div class="mid">
        <div class="nm">
          <b>{{ careName }}</b>
          <span class="tag">人工服务</span>
        </div>
        <p class="sub">{{ careSub }}</p>
      </div>
      <button type="button" class="act" :disabled="contacting" @click="emit('contact')">
        {{ contacting ? '打开中…' : careCta }}
        <i v-if="unread > 0 && !contacting" class="badge">{{ unread > 99 ? '99+' : unread }}</i>
      </button>
    </div>
    <p class="hint">与健管师的沟通是人工服务，不会附带你和健康助手的对话内容。</p>
  </section>

  <section v-else-if="mode === 'free'" class="card free" aria-label="专属服务">
    <div class="row">
      <span class="ico" aria-hidden="true">
        <svg viewBox="0 0 24 24">
          <path d="M12 3l7 3v5c0 5-3.5 8.5-7 10-3.5-1.5-7-5-7-10V6l7-3z" />
          <path d="M9 12l2 2 4-4" />
        </svg>
      </span>
      <div class="mid">
        <div class="nm"><b>需要更专业的健康管理？</b></div>
        <p class="sub">加入机构健管服务，获得专属健管师陪伴。</p>
      </div>
      <button type="button" class="act" @click="emit('join')">立即加入 ›</button>
    </div>
  </section>
</template>

<style scoped>
.card {
  margin: 12px var(--as-gutter) 0;
  padding: 14px 16px;
  border-radius: var(--as-radius);
  background: var(--as-card);
  box-shadow: var(--as-elev);
}
.row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.avatar {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 50%;
  object-fit: cover;
  background: var(--as-brand-soft);
}
.ico {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  background: var(--as-accent-soft);
  color: var(--as-accent);
}
.ico svg {
  width: 22px;
  height: 22px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.mid {
  flex: 1;
  min-width: 0;
}
.nm {
  display: flex;
  align-items: center;
  gap: 6px;
}
.nm b {
  font-size: 15px;
  font-weight: 800;
  color: var(--as-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tag {
  flex: none;
  padding: 0 6px;
  border-radius: 6px;
  background: var(--as-brand-soft);
  color: var(--as-brand-deep);
  font-size: 11px;
  font-weight: 700;
}
.sub {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: var(--as-muted);
}
.act {
  position: relative;
  flex: none;
  height: 34px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  background: var(--as-brand);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
}
.act.ghost {
  background: var(--as-accent-soft);
  color: var(--as-accent);
}
.act:disabled {
  opacity: 0.6;
  cursor: default;
}
.badge {
  position: absolute;
  top: -6px;
  right: -4px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--as-danger);
  color: #fff;
  font-size: 10px;
  font-style: normal;
  line-height: 16px;
  text-align: center;
}
.hint {
  margin: 10px 0 0;
  padding-top: 10px;
  border-top: 1px solid var(--as-line);
  font-size: 12px;
  line-height: 1.45;
  color: var(--as-muted);
}
.card.skel {
  display: flex;
  align-items: center;
  gap: 12px;
}
.skel .a {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 50%;
}
.skel .m {
  flex: 1;
  display: grid;
  gap: 8px;
}
.skel .b {
  height: 14px;
  width: 50%;
}
.skel .c {
  height: 12px;
  width: 80%;
}
</style>
