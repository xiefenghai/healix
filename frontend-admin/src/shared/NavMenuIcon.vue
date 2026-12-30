<script setup lang="ts">
/**
 * 机构工作台侧栏微双色导航图标：内联 SVG，颜色跟随 currentColor。
 */
import { computed, useId } from 'vue'
import cockpitSvg from '../assets/icons/nav/nav-cockpit.svg?raw'
import todaySvg from '../assets/icons/nav/nav-today.svg?raw'
import patientsSvg from '../assets/icons/nav/nav-patients.svg?raw'
import tasksSvg from '../assets/icons/nav/nav-tasks.svg?raw'
import chatSvg from '../assets/icons/nav/nav-chat.svg?raw'
import adherenceSvg from '../assets/icons/nav/nav-adherence.svg?raw'
import recipesSvg from '../assets/icons/nav/nav-recipes.svg?raw'
import evidenceSvg from '../assets/icons/nav/nav-evidence.svg?raw'
import groupsSvg from '../assets/icons/nav/nav-groups.svg?raw'
import membersSvg from '../assets/icons/nav/nav-members.svg?raw'
import analyticsSvg from '../assets/icons/nav/nav-analytics.svg?raw'
import type { NavMenuIconName } from './nav-menu-icon'

const ICONS: Record<NavMenuIconName, string> = {
  cockpit: cockpitSvg,
  today: todaySvg,
  patients: patientsSvg,
  tasks: tasksSvg,
  chat: chatSvg,
  adherence: adherenceSvg,
  recipes: recipesSvg,
  evidence: evidenceSvg,
  groups: groupsSvg,
  members: membersSvg,
  analytics: analyticsSvg,
}

const props = defineProps<{ name: string }>()

const uid = useId().replace(/[^a-zA-Z0-9_-]/g, '')

const markup = computed(() => {
  const raw = ICONS[props.name as NavMenuIconName]
  if (!raw) return ''
  return raw.replaceAll('nav-groups-cut', `nav-groups-cut-${uid}`)
})
</script>

<template>
  <span v-if="markup" class="nav-menu-icon" aria-hidden="true" v-html="markup" />
</template>

<style scoped>
.nav-menu-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  flex: none;
  color: inherit;
}

.nav-menu-icon :deep(svg) {
  display: block;
  width: 18px;
  height: 18px;
}
</style>
