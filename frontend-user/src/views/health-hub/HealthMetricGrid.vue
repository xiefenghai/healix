<script setup lang="ts">
export type MetricCard = {
  key: string
  name: string
  value: string
  unit: string
  hasValue: boolean
  footer: string
  tone?: 'ok' | 'warn' | 'mute' | null
  to: string
}

const props = defineProps<{
  items: MetricCard[]
  /** 当前联动健康趋势的指标 */
  activeKey?: string
}>()

const emit = defineEmits<{
  (e: 'trends'): void
  (e: 'open', to: string): void
  (e: 'select', key: string): void
}>()

function onCardClick(c: MetricCard) {
  if (c.key === 'weight' || c.key === 'bp' || c.key === 'sugar') {
    emit('select', c.key)
    return
  }
  emit('open', c.to)
}
</script>

<template>
  <section class="sec">
    <div class="sec-hd">
      <h2>身体指标</h2>
      <button type="button" class="link" @click="emit('trends')">查看趋势 ›</button>
    </div>
    <div class="grid">
      <button
        v-for="c in items"
        :key="c.key"
        type="button"
        class="card"
        :class="[`k-${c.key}`, { on: props.activeKey === c.key }]"
        @click="onCardClick(c)"
      >
        <div class="top">
          <span class="ico" aria-hidden="true">
            <slot :name="`icon-${c.key}`" />
          </span>
          <span class="nm">{{ c.name }}</span>
        </div>
        <div class="val">
          <strong :class="{ dash: !c.hasValue }">{{ c.value }}</strong>
          <em v-if="c.hasValue">{{ c.unit }}</em>
        </div>
        <p class="ft" :class="c.tone || undefined">{{ c.footer }}</p>
      </button>
    </div>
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
.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.card {
  min-width: 0;
  padding: 12px;
  border-radius: 14px;
  border: 1px solid #e6eef5;
  background: #fff;
  text-align: left;
  cursor: pointer;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.03);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.card.on {
  border-color: rgba(35, 155, 114, 0.45);
  box-shadow: 0 2px 10px rgba(35, 155, 114, 0.12);
}
.top {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.ico {
  width: 36px;
  height: 36px;
  border-radius: 0;
  display: grid;
  place-items: center;
  background: transparent;
  overflow: hidden;
}
.nm {
  font-size: 13px;
  font-weight: 700;
  color: #3d4f5f;
}
.val {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin-bottom: 4px;
}
.val strong {
  font-size: 22px;
  font-weight: 800;
  color: #1f2a37;
  line-height: 1.1;
}
.val strong.dash {
  color: #94a3b8;
}
.val em {
  font-style: normal;
  font-size: 12px;
  color: #627d98;
  font-weight: 600;
}
.ft {
  margin: 0;
  font-size: 11px;
  color: #627d98;
  line-height: 1.35;
}
.ft.ok {
  color: #1b7a5a;
  font-weight: 700;
}
.ft.warn {
  color: #b76a00;
  font-weight: 700;
}
@media (max-width: 340px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
</style>
