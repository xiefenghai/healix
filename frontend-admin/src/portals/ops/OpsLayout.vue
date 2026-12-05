<script setup lang="ts">
import { computed } from 'vue'
import AdminShell from '../../shared/AdminShell.vue'
import { isOpsSuperAdmin } from '../../shared/http'

const baseMenus = [
  { path: '/ops/tenants', label: '租户管理', icon: 'office', group: '平台' },
  { path: '/ops/jobs', label: '平台任务', icon: 'timer', group: '平台' },
  { path: '/ops/patients', label: '用户检索', icon: 'user', group: '平台' },
]

const aiObsMenus = [
  { path: '/ops/ai-obs/overview', label: '运行总览', icon: 'dashboard', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/traces', label: '链路追踪', icon: 'data', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/agents', label: 'Agent 分析', icon: 'chart', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/tools', label: 'Tool 分析', icon: 'ticket', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/models', label: '模型分析', icon: 'reading', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/guards', label: '安全拦截', icon: 'staff', group: 'AI 链路观测' },
  { path: '/ops/ai-obs/settings', label: '观测配置', icon: 'office', group: 'AI 链路观测' },
]

const menus = computed(() => (isOpsSuperAdmin() ? [...baseMenus, ...aiObsMenus] : baseMenus))
</script>

<template>
  <AdminShell title="平台超管" :menus="menus">
    <RouterView />
  </AdminShell>
</template>
