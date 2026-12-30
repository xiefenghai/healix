<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'

const props = withDefaults(defineProps<{
  title: string
  summary: string
  details: string
  playKey: number
  show?: boolean
  tone?: 'ok' | 'pending'
}>(), { tone: 'ok' })

const open = ref(false)
const burst = ref(false)
let burstTimer = 0

const rayColors = ['#f59e0b', '#fde68a', '#ffffff', '#22c55e', '#fbbf24', '#86efac']
const fireworkRays = Array.from({ length: 18 }, (_, idx) => ({
  rot: `${idx * 20}deg`,
  dist: `${42 + (idx % 3) * 8}px`,
  delay: `${(idx % 5) * 0.018}s`,
  color: rayColors[idx % rayColors.length],
  len: `${18 + (idx % 3) * 4}px`,
}))

const fireworkSparks = Array.from({ length: 14 }, (_, idx) => {
  const angle = (Math.PI * 2 * idx) / 14 - Math.PI / 2
  const dist = 34 + (idx % 4) * 7
  return {
    dx: `${Math.round(Math.cos(angle) * dist)}px`,
    dy: `${Math.round(Math.sin(angle) * dist)}px`,
    delay: `${0.04 + (idx % 4) * 0.02}s`,
    color: rayColors[(idx + 2) % rayColors.length],
    size: `${idx % 3 === 0 ? 6 : 4}px`,
  }
})

function reducedMotion() {
  return typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

function clearBurstTimer() {
  if (burstTimer) {
    window.clearTimeout(burstTimer)
    burstTimer = 0
  }
}

function playBurst() {
  clearBurstTimer()
  burst.value = false
  if (reducedMotion()) return
  // 结果条先淡入，勾露出来后再绽放烟花
  burstTimer = window.setTimeout(() => {
    burst.value = true
    burstTimer = window.setTimeout(() => {
      burst.value = false
      burstTimer = 0
    }, 1100)
  }, 140)
}

watch(
  () => [props.playKey, props.show] as const,
  ([, show], prev) => {
    open.value = false
    if (show && prev?.[1] === false && props.tone !== 'pending') playBurst()
  },
)

onUnmounted(clearBurstTimer)
</script>

<template>
  <section class="zt-demo-done zt-demo-layer" :class="{ 'is-off': show === false, 'is-pending': tone === 'pending' }" :aria-hidden="show === false">
    <div class="zt-demo-done-main">
      <span class="zt-demo-done-ico" :class="{ 'is-burst': burst && tone !== 'pending' }" aria-hidden="true">
        <svg v-if="tone === 'pending'" viewBox="0 0 24 24" width="34" height="34" fill="none">
          <circle cx="12" cy="12" r="10" fill="#ea580c" />
          <path d="M12 7.2v5.1l3.1 1.9" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        <svg v-else viewBox="0 0 24 24" width="34" height="34" fill="none">
          <circle cx="12" cy="12" r="10" fill="#16a34a" />
          <path d="M7.5 12.2 10.4 15l6.1-6.4" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        <span v-if="tone !== 'pending'" class="zt-fw">
          <i class="zt-fw-flash" />
          <i
            v-for="(ray, idx) in fireworkRays"
            :key="'ray-' + idx"
            class="zt-fw-ray"
            :style="{
              '--rot': ray.rot,
              '--dist': ray.dist,
              '--burst-delay': ray.delay,
              '--burst-color': ray.color,
              '--ray-len': ray.len,
            }"
          />
          <i
            v-for="(spark, idx) in fireworkSparks"
            :key="'spark-' + idx"
            class="zt-fw-spark"
            :style="{
              '--dx': spark.dx,
              '--dy': spark.dy,
              '--burst-delay': spark.delay,
              '--burst-color': spark.color,
              '--burst-size': spark.size,
            }"
          />
        </span>
      </span>
      <img class="zt-demo-done-robot" src="/images/agent-robot-cutout.png" alt="" />
      <div>
        <strong>{{ title }}</strong>
        <p>{{ summary }}</p>
      </div>
      <button type="button" class="zt-demo-done-more" @click="open = !open">
        {{ open ? '收起详情' : '查看详情' }}
        <span aria-hidden="true">{{ open ? '‹' : '›' }}</span>
      </button>
    </div>
    <p v-if="open" class="zt-demo-done-detail">{{ details }}</p>
  </section>
</template>
