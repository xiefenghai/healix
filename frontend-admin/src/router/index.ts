import { createRouter, createWebHistory } from 'vue-router'
import { getAud, getCurrentOrgId, getEntry, getOpsRole, getToken, hasRole } from '../shared/http'

/**
 * B/Ops 路由。
 * - meta.aud：JWT 受众（ops | b），鉴权用
 * - meta.entry：门户会话（ops | tenant | workspace），决定壳与菜单
 */
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/entry' },
    { path: '/entry', component: () => import('../shared/EntryView.vue'), meta: { public: true } },
    {
      path: '/login/:entry(ops|tenant|workspace)',
      component: () => import('../shared/LoginView.vue'),
      meta: { public: true },
    },
    {
      path: '/ops',
      component: () => import('../portals/ops/OpsLayout.vue'),
      meta: { aud: 'ops', entry: 'ops' },
      children: [
        { path: '', redirect: '/ops/tenants' },
        { path: 'tenants', component: () => import('../portals/ops/TenantsView.vue') },
        { path: 'tenants/:id', component: () => import('../portals/ops/TenantDetailView.vue') },
        { path: 'jobs', component: () => import('../portals/ops/PlatformJobsView.vue') },
        { path: 'patients', component: () => import('../portals/ops/PatientSearchView.vue') },
        { path: 'security', component: () => import('../shared/SecuritySettingsView.vue') },
        {
          path: 'ai-obs/overview',
          component: () => import('../portals/ops/ai-obs/AiObsOverviewView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/traces',
          component: () => import('../portals/ops/ai-obs/AiObsTracesView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/traces/:traceId',
          component: () => import('../portals/ops/ai-obs/AiObsTraceDetailView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/agents',
          component: () => import('../portals/ops/ai-obs/AiObsAgentsView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/tools',
          component: () => import('../portals/ops/ai-obs/AiObsToolsView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/models',
          component: () => import('../portals/ops/ai-obs/AiObsModelsView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/guards',
          component: () => import('../portals/ops/ai-obs/AiObsGuardsView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
        {
          path: 'ai-obs/settings',
          component: () => import('../portals/ops/ai-obs/AiObsSettingsView.vue'),
          meta: { opsRole: 'SUPER_ADMIN' },
        },
      ],
    },
    {
      path: '/tenant',
      component: () => import('../portals/tenant/TenantLayout.vue'),
      meta: { aud: 'b', entry: 'tenant', role: 'TENANT_ADMIN' },
      children: [
        { path: '', redirect: '/tenant/orgs' },
        { path: 'orgs', component: () => import('../portals/tenant/TenantOrgsView.vue') },
        { path: 'staff', component: () => import('../portals/tenant/TenantStaffView.vue') },
        {
          path: 'followup-schedule',
          component: () => import('../portals/tenant/TenantFollowupScheduleView.vue'),
        },
        { path: 'patient-merge', component: () => import('../portals/tenant/TenantPatientMergeView.vue') },
        {
          path: 'ai-usage',
          component: () => import('../portals/tenant/TenantAiUsageView.vue'),
          meta: { role: 'TENANT_ADMIN' },
        },
        { path: 'security', component: () => import('../shared/SecuritySettingsView.vue') },
      ],
    },
    {
      path: '/workspace',
      component: () => import('../portals/workspace/WorkspaceLayout.vue'),
      meta: { aud: 'b', entry: 'workspace' },
      children: [
        {
          path: '',
          redirect: () => (getCurrentOrgId() ? '/workspace/today' : '/workspace/orgs'),
        },
        { path: 'orgs', component: () => import('../portals/workspace/OrgPickerView.vue') },
        { path: 'security', component: () => import('../shared/SecuritySettingsView.vue') },
        {
          path: 'today',
          component: () => import('../portals/workspace/TodayOverviewView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'cockpit',
          component: () => import('../portals/workspace/CockpitView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'today-tasks',
          component: () => import('../portals/workspace/TodayTasksView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'tasks',
          component: () => import('../portals/workspace/WorkspaceTasksView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'care-chat/:peopleId?',
          component: () => import('../portals/workspace/WorkspaceCareChatView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'staff',
          component: () => import('../portals/workspace/OrgStaffView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'care-teams',
          component: () => import('../portals/workspace/CareTeamsView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'care-teams/:teamId',
          redirect: (to) => ({
            path: '/workspace/care-teams',
            query: { teamId: String(to.params.teamId || '') },
          }),
        },
        {
          path: 'patients',
          component: () => import('../portals/workspace/PatientsView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'adherence',
          component: () => import('../portals/workspace/AdherenceBoardView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'recipes',
          component: () => import('../portals/workspace/OrgRecipesView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'guidelines',
          component: () => import('../portals/workspace/GuidelineLibraryView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'ops-stats',
          component: () => import('../portals/workspace/OpsStatsView.vue'),
          meta: { requireOrg: true },
        },
        {
          path: 'patients/:peopleId/intake',
          component: () => import('../portals/workspace/PatientIntakeView.vue'),
          meta: { requireOrg: true, fullscreen: true },
        },
        {
          path: 'intake-responses/:responseId',
          component: () => import('../portals/workspace/PatientIntakeDetailView.vue'),
          meta: { requireOrg: true, fullscreen: true },
        },
        {
          path: 'patients/:peopleId/care-plan/compose',
          component: () => import('../portals/workspace/PatientCarePlanView.vue'),
          meta: { requireOrg: true, fullscreen: true },
        },
        {
          path: 'patients/:peopleId',
          component: () => import('../portals/workspace/PatientDetailLayout.vue'),
          meta: { requireOrg: true },
          redirect: (to) => `/workspace/patients/${to.params.peopleId}/persona`,
          children: [
            {
              path: 'archive',
              component: () => import('../portals/workspace/PatientArchiveView.vue'),
            },
            {
              path: 'persona',
              component: () => import('../portals/workspace/PatientPersonaPanel.vue'),
            },
            {
              path: 'medications',
              component: () => import('../portals/workspace/PatientMedicationView.vue'),
            },
            {
              path: 'care-plan',
              component: () => import('../portals/workspace/PatientCarePlanView.vue'),
            },
            {
              path: 'diet',
              component: () => import('../portals/workspace/PatientDietView.vue'),
            },
            {
              path: 'exercise',
              component: () => import('../portals/workspace/PatientExerciseView.vue'),
            },
            {
              path: 'lifestyle',
              component: () => import('../portals/workspace/PatientLifestyleView.vue'),
            },
            {
              path: 'adherence',
              component: () => import('../portals/workspace/PatientAdherenceView.vue'),
            },
            {
              path: 'followups',
              component: () => import('../portals/workspace/PatientFollowupView.vue'),
            },
            {
              path: 'health-reports',
              component: () => import('../portals/workspace/PatientHealthReportView.vue'),
            },
            {
              path: 'assessments',
              component: () => import('../portals/workspace/PatientAssessmentsView.vue'),
            },
            {
              path: 'observations',
              component: () => import('../portals/workspace/PatientObservationLayout.vue'),
              redirect: (to) => `/workspace/patients/${to.params.peopleId}/observations/metrics`,
              children: [
                {
                  path: 'metrics',
                  component: () => import('../portals/workspace/PatientMetricView.vue'),
                },
                {
                  path: 'trends',
                  component: () => import('../portals/workspace/PatientMetricTrendView.vue'),
                },
                {
                  path: 'labs',
                  component: () => import('../portals/workspace/PatientLabView.vue'),
                },
                {
                  path: 'exams',
                  component: () => import('../portals/workspace/PatientExamView.vue'),
                },
              ],
            },
            {
              path: 'revisions',
              component: () => import('../portals/workspace/PatientRevisionView.vue'),
            },
            {
              path: 'chat',
              component: () => import('../portals/workspace/PatientChatView.vue'),
            },
          ],
        },
      ],
    },
  ],
})

router.beforeEach((to) => {
  if (to.meta.public) return true
  if (!getToken()) return { path: '/entry' }

  const needAud = to.meta.aud as string | undefined
  if (needAud && getAud() !== needAud) return { path: '/entry' }

  const needEntry = to.meta.entry as string | undefined
  if (needEntry && getEntry() !== needEntry) return { path: '/entry' }

  const needRole = to.meta.role as string | undefined
  if (needRole && !hasRole(needRole)) return { path: '/entry' }

  const needOpsRole = to.meta.opsRole as string | undefined
  if (needOpsRole && getOpsRole() !== needOpsRole) return { path: '/ops/tenants' }

  if (to.meta.requireOrg && !getCurrentOrgId()) {
    return { path: '/workspace/orgs' }
  }
  return true
})

export default router
