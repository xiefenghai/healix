<script setup lang="ts">
import AdminShell from '../../shared/AdminShell.vue'

const menus = [
  { path: '/tenant/orgs', label: '机构管理', icon: 'office', group: '租户管理' },
  { path: '/tenant/staff', label: '账号与权限', icon: 'user', group: '租户管理' },
  { path: '/tenant/followup-schedule', label: '随访排期', icon: 'timer', group: '租户管理' },
  { path: '/tenant/patient-merge', label: '档案合并', icon: 'merge', group: '租户管理' },
  { path: '/tenant/ai-usage', label: 'AI 使用分析', icon: 'chart', group: 'AI 服务' },
]
</script>

<template>
  <AdminShell title="租户管理" :menus="menus">
    <RouterView />
  </AdminShell>
</template>
