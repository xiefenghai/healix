<script setup lang="ts">
import { serviceFlowStages as stages } from './capability-catalog'

defineProps<{ activeIndex: number }>()
defineEmits<{ select: [index: number] }>()

const loopActions = [
  { label: '重新评估', target: 1 },
  { label: '调整方案', target: 2 },
  { label: '开启随访', target: 3 },
]
</script>

<template>
  <section class="zt-flow" aria-labelledby="zt-flow-title">
    <header class="zt-flow-head">
      <svg class="zt-flow-head-ico" viewBox="0 0 24 24" width="18" height="18" fill="none" aria-hidden="true">
        <circle cx="6" cy="18" r="2.5" stroke="currentColor" stroke-width="1.8" />
        <circle cx="18" cy="6" r="2.5" stroke="currentColor" stroke-width="1.8" />
        <path d="M8.5 18H16a3 3 0 0 0 0-6H8a3 3 0 0 1 0-6h7.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
      </svg>
      <h3 id="zt-flow-title">Healix 标准健康管理服务流程</h3>
      <span class="zt-flow-badge">
        <svg viewBox="0 0 16 16" width="12" height="12" fill="none" aria-hidden="true">
          <path d="M13 6.5A5.2 5.2 0 0 0 3.6 5M3 9.5a5.2 5.2 0 0 0 9.4 1.5M3.4 2.4V5.4h3M12.6 13.6v-3h-3" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        全周期闭环管理
      </span>
      <span class="zt-flow-meta">六大服务阶段 · 核心动态干预</span>
    </header>

    <div class="zt-flow-body">
      <div class="zt-flow-track">
        <button
          type="button"
          class="zt-flow-stage is-side"
          :class="{ 'is-active': activeIndex === 0 }"
          :aria-pressed="activeIndex === 0"
          @click="$emit('select', 0)"
        >
          <svg class="zt-flow-ico" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <circle cx="9" cy="7.5" r="3.5" />
            <path d="M3 19.5c0-3.4 2.6-6 6-6 1.2 0 2.3.3 3.2.9" />
            <rect x="13.5" y="11.5" width="7.5" height="9" rx="1.5" />
            <path d="M15.8 14.8h3M15.8 17.4h3" />
          </svg>
          <span class="zt-flow-title">
            <span class="zt-flow-no">01</span>
            <strong>{{ stages[0].title }}</strong>
          </span>
          <span class="zt-flow-tag">{{ stages[0].aiTag }}</span>
        </button>

        <svg class="zt-flow-arrow" viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
          <path d="M2.5 8h10.5M9 4l4 4-4 4" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>

        <div class="zt-flow-core" role="group" aria-label="核心动态干预区">
          <span class="zt-flow-core-label">✦ 核心动态干预区</span>
          <div class="zt-flow-core-stages">
            <template v-for="(stage, offset) in stages.slice(1, 4)" :key="stage.title">
              <button
                type="button"
                class="zt-flow-stage is-core"
                :class="{ 'is-active': activeIndex === offset + 1 }"
                :aria-pressed="activeIndex === offset + 1"
                @click="$emit('select', offset + 1)"
              >
                <svg class="zt-flow-ico" viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <template v-if="stage.icon === 'assess'">
                    <path d="M6 3.5H4.5v5a4.5 4.5 0 0 0 9 0v-5H12" />
                    <path d="M9 13v2.5a4.5 4.5 0 0 0 9 0V12" />
                    <circle cx="18" cy="10" r="2" />
                  </template>
                  <template v-else-if="stage.icon === 'plan'">
                    <rect x="5" y="4.5" width="14" height="16.5" rx="2.2" />
                    <rect x="9" y="2.8" width="6" height="3.4" rx="1.2" fill="#fff" />
                    <path d="m8.5 11 1.2 1.2 2-2.2M14 11.2h2M8.5 16l1.2 1.2 2-2.2M14 16.2h2" />
                  </template>
                  <template v-else>
                    <path d="M12 20s-8-4.8-8-10.4A4.4 4.4 0 0 1 12 7a4.4 4.4 0 0 1 8 2.6C20 15.2 12 20 12 20Z" />
                    <path d="M7 12h2.4l1.3-2.4 2 4.6 1.4-2.2H17" />
                  </template>
                </svg>
                <span class="zt-flow-title">
                  <span class="zt-flow-no">{{ String(offset + 2).padStart(2, '0') }}</span>
                  <strong>{{ stage.title }}</strong>
                </span>
                <span class="zt-flow-tag">{{ stage.aiTag }}</span>
              </button>
              <svg v-if="offset < 2" class="zt-flow-arrow" viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
                <path d="M2.5 8h10.5M9 4l4 4-4 4" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </template>
          </div>

          <div class="zt-flow-loop" role="group" aria-label="动态闭环机制">
            <span class="zt-flow-hub-title">
              <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
                <path d="M9.2 1.5 3.5 9h4l-.7 5.5L12.5 7h-4Z" fill="currentColor" />
              </svg>
              随时触发 · 动态闭环
            </span>
            <div class="zt-flow-hub">
              <div v-for="action in loopActions" :key="action.target" class="zt-flow-hub-cell">
                <span class="zt-flow-up" aria-hidden="true">
                  <svg viewBox="0 0 16 22" width="16" height="22" fill="none">
                    <path d="M8 20V5M3.2 9.4 8 4.4l4.8 5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </span>
                <button
                  type="button"
                  class="zt-flow-hub-btn"
                  :class="{ 'is-active': action.target === activeIndex }"
                  @click="$emit('select', action.target)"
                >
                  <svg viewBox="0 0 16 16" width="13" height="13" fill="none" aria-hidden="true">
                    <path d="M13 8a5 5 0 1 1-1.5-3.6M11.8 1.8v2.8H9" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                  {{ action.label }}
                </button>
              </div>
            </div>
          </div>
        </div>

        <svg class="zt-flow-arrow" viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
          <path d="M2.5 8h10.5M9 4l4 4-4 4" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>

        <button
          type="button"
          class="zt-flow-stage is-side"
          :class="{ 'is-active': activeIndex === 4 }"
          :aria-pressed="activeIndex === 4"
          @click="$emit('select', 4)"
        >
          <svg class="zt-flow-ico" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M6 3h8.5L19 7.5V19a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z" />
            <path d="M14 3v5h5M8.5 17.5v-3M11.5 17.5V12M14.5 17.5v-4" />
          </svg>
          <span class="zt-flow-title">
            <span class="zt-flow-no">05</span>
            <strong>{{ stages[4].title }}</strong>
          </span>
          <span class="zt-flow-tag">{{ stages[4].aiTag }}</span>
        </button>

        <svg class="zt-flow-arrow" viewBox="0 0 16 16" width="14" height="14" fill="none" aria-hidden="true">
          <path d="M2.5 8h10.5M9 4l4 4-4 4" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
        </svg>

        <button
          type="button"
          class="zt-flow-stage is-side"
          :class="{ 'is-active': activeIndex === 5 }"
          :aria-pressed="activeIndex === 5"
          @click="$emit('select', 5)"
        >
          <svg class="zt-flow-ico" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <circle cx="9.5" cy="8" r="3.5" />
            <path d="M3.5 20c0-3.4 2.6-6 6-6 1.4 0 2.6.4 3.6 1.2" />
            <path d="m17.5 12.5.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9Z" />
          </svg>
          <span class="zt-flow-title">
            <span class="zt-flow-no">06</span>
            <strong>{{ stages[5].title }}</strong>
          </span>
          <span class="zt-flow-tag">{{ stages[5].aiTag }}</span>
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.zt-flow {
  --flow-blue: #1677ff;
  --flow-ink: #1458c4;
  container-type: inline-size;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  height: 100%;
}

.zt-flow-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.zt-flow-head-ico {
  flex-shrink: 0;
  color: var(--flow-blue);
}

.zt-flow-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  line-height: 1.35;
  color: var(--zt-ink, #0f172a);
  white-space: nowrap;
}

.zt-flow-badge {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #e7f1ff;
  color: var(--flow-ink);
  font-size: 11px;
  font-weight: 600;
  line-height: 1.4;
  white-space: nowrap;
}

.zt-flow-meta {
  flex-shrink: 0;
  margin-left: auto;
  padding: 2px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  color: #3d5270;
  font-size: 11px;
  line-height: 1.4;
  white-space: nowrap;
}

.zt-flow-body {
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  justify-content: center;
  min-width: 0;
  min-height: 0;
}

.zt-flow-track {
  display: grid;
  grid-template-columns: minmax(0, 0.76fr) 14px minmax(0, 3.36fr) 14px minmax(0, 0.76fr) 14px minmax(0, 0.76fr);
  grid-template-rows: auto auto;
  align-items: center;
  column-gap: 4px;
  row-gap: 10px;
  min-width: 0;
  padding-top: 10px;
}

.zt-flow-track > .zt-flow-stage.is-side,
.zt-flow-track > .zt-flow-arrow {
  grid-row: 1;
}

.zt-flow-core {
  position: relative;
  display: grid;
  grid-template-rows: subgrid;
  grid-row: 1 / span 2;
  min-width: 0;
  padding: 18px 12px 12px;
  border: 1.5px solid #93c5fd;
  border-radius: 16px;
  background: linear-gradient(180deg, #eff6ff 0%, #f8fbff 100%);
}

.zt-flow-core-label {
  position: absolute;
  top: -11px;
  left: 50%;
  transform: translateX(-50%);
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 12px;
  border-radius: 999px;
  background: #dbeafe;
  color: #1e3a8a;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.zt-flow-core-stages {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 16px minmax(0, 1fr) 16px minmax(0, 1fr);
  align-items: center;
  gap: 6px;
}

.zt-flow-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-start;
  gap: 5px;
  min-width: 0;
  margin: 0;
  padding: 10px 6px 9px;
  border: 1px solid #dce6f4;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.04);
  font: inherit;
  color: inherit;
  text-align: center;
  box-sizing: border-box;
  cursor: pointer;
  transition: transform 0.2s ease, border-color 0.2s ease, background-color 0.2s ease, box-shadow 0.2s ease;
}

.zt-flow-stage.is-side {
  padding: 8px 4px 7px;
  border-color: #e6eef8;
  background: #fcfdff;
  box-shadow: none;
}

.zt-flow-stage.is-core {
  min-height: 100px;
  border-color: #93c5fd;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.08);
}

.zt-flow-stage.is-core .zt-flow-title {
  white-space: nowrap;
}

.zt-flow-stage:hover {
  transform: translateY(-2px);
  border-color: #8bb8f8;
  box-shadow: 0 6px 14px rgba(22, 119, 255, 0.1);
}

.zt-flow-stage:focus-visible,
.zt-flow-hub-btn:focus-visible {
  outline: 2px solid #93c5fd;
  outline-offset: 2px;
}

.zt-flow-stage.is-active {
  border-color: var(--flow-blue);
  background: #eaf2ff;
  box-shadow: inset 0 0 0 1px var(--flow-blue), 0 6px 16px rgba(22, 119, 255, 0.14);
}

.zt-flow-ico {
  flex-shrink: 0;
  color: var(--flow-blue);
}

.zt-flow-stage.is-side .zt-flow-ico {
  color: #4d82d6;
}

.zt-flow-title {
  display: block;
  max-width: 100%;
  line-height: 1.3;
  text-wrap: balance;
}

.zt-flow-no {
  margin-right: 4px;
  color: var(--flow-ink);
  font-size: 12px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.zt-flow-stage strong {
  font-size: 13px;
  font-weight: 700;
  line-height: 1.3;
  color: #1e293b;
}

.zt-flow-stage.is-side .zt-flow-title {
  white-space: nowrap;
}

.zt-flow-stage.is-side strong {
  font-size: 12px;
  font-weight: 600;
  color: #334155;
}

.zt-flow-stage.is-active strong {
  color: var(--flow-ink);
}

.zt-flow-tag {
  margin-top: auto;
  padding: 1px 7px;
  border-radius: 999px;
  background: #f1f5fb;
  color: #3d5a85;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.5;
  white-space: nowrap;
}

.zt-flow-stage.is-side .zt-flow-tag {
  background: #f4f7fb;
  color: #4b6284;
  font-weight: 500;
}

.zt-flow-stage.is-active .zt-flow-tag {
  background: #fff;
  color: var(--flow-ink);
}

.zt-flow-arrow {
  justify-self: center;
  color: #3b82f6;
  pointer-events: none;
}

.zt-flow-loop {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 2px 4px 0;
}

.zt-flow-hub-title {
  align-self: center;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 10px;
  border-radius: 999px;
  background: #1d4ed8;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.zt-flow-hub {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.zt-flow-hub-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  min-width: 0;
}

.zt-flow-up {
  display: inline-flex;
  color: #1d4ed8;
}

.zt-flow-hub-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-width: 116px;
  height: 32px;
  padding: 0 14px;
  border: 1.5px solid #60a5fa;
  border-radius: 999px;
  background: #fff;
  color: #1e3a66;
  font: inherit;
  font-size: 13px;
  font-weight: 700;
  white-space: nowrap;
  cursor: pointer;
}

.zt-flow-hub-btn:hover {
  border-color: #60a5fa;
  color: var(--flow-ink);
}

.zt-flow-hub-btn.is-active {
  border-color: #1d4ed8;
  background: #1d4ed8;
  color: #fff;
}

@container (max-width: 900px) {
  .zt-flow-meta {
    display: none;
  }

  .zt-flow-track {
    grid-template-columns: minmax(102px, 0.78fr) 12px minmax(0, 3.45fr) 12px minmax(102px, 0.78fr) 12px minmax(102px, 0.78fr);
  }

  .zt-flow-stage strong,
  .zt-flow-stage.is-side strong {
    font-size: 12px;
  }

  .zt-flow-stage.is-core {
    padding-left: 4px;
    padding-right: 4px;
  }

  .zt-flow-hub-btn {
    min-width: 0;
    width: 100%;
    padding: 0 8px;
    font-size: 12px;
  }
}

@container (max-width: 740px) {
  .zt-flow-stage.is-side .zt-flow-title,
  .zt-flow-stage.is-core .zt-flow-title {
    white-space: normal;
  }

  .zt-flow-track {
    grid-template-columns: minmax(88px, 0.72fr) 10px minmax(0, 3.2fr) 10px minmax(88px, 0.72fr) 10px minmax(88px, 0.72fr);
  }

  .zt-flow-core {
    padding-left: 8px;
    padding-right: 8px;
  }

  .zt-flow-hub-btn {
    min-width: 0;
    width: 100%;
    padding: 0 6px;
    font-size: 12px;
  }
}

@container (max-width: 620px) {
  .zt-flow-head {
    flex-wrap: wrap;
  }

  .zt-flow-head h3 {
    white-space: normal;
  }

  .zt-flow-track {
    grid-template-columns: 1fr;
    grid-template-rows: none;
    padding-top: 12px;
  }

  .zt-flow-track > .zt-flow-stage.is-side,
  .zt-flow-track > .zt-flow-arrow,
  .zt-flow-core {
    grid-row: auto;
  }

  .zt-flow-core {
    display: flex;
    flex-direction: column;
    gap: 12px;
  }

  .zt-flow-arrow {
    display: none;
  }

  .zt-flow-core-stages,
  .zt-flow-hub {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .zt-flow-stage {
    transition: none;
  }

  .zt-flow-stage:hover {
    transform: none;
  }
}
</style>
