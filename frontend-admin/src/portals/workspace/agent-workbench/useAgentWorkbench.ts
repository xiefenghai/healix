import { computed, onBeforeUnmount, ref } from 'vue'
import { api } from '../../../shared/http'
import { createSampleWorkflow, toWbPatient, type WbBridge, type WbMessage, type WbTeam } from './workbench-data'

export function useAgentWorkbench(bridge: () => WbBridge) {
  const teams = computed<WbTeam[]>(() => bridge().teams.map((g) => ({ id: g.careTeamId, name: g.careTeamName })))
  const pool = computed(() => bridge().pool.map((c) => toWbPatient(c, null)))
  const mine = computed(() => bridge().teams.flatMap((g) => g.cards.map((c) => toWbPatient(c, g.careTeamId))))
  const step = computed(() => (!bridge().hasTeam && !teams.value.length ? 1 : !mine.value.length ? 2 : 3))

  async function claim(ids: string[], teamId: string) {
    const ok: string[] = []
    const failed: string[] = []
    for (const id of ids) {
      try {
        await api(`/api/b/v1/patients/${encodeURIComponent(id)}/care-team`, {
          method: 'PUT',
          body: JSON.stringify({ careTeamId: teamId }),
        })
        ok.push(id)
      } catch {
        failed.push(pool.value.find((p) => p.id === id)?.name || id)
      }
    }
    return { ok, failed }
  }

  /* 示例患者体验：只在本地演示，不进入真实会话 */
  const sampleMessages = ref<WbMessage[]>([])
  const sampleThinking = ref(false)
  const sampleDraft = ref('')
  const inSample = computed(() => sampleMessages.value.length > 0)
  let seq = 0
  let replyTimer: number | undefined

  function push(msg: Omit<WbMessage, 'id'>) {
    sampleMessages.value.push({ ...msg, id: ++seq })
  }

  function reply(build: () => Omit<WbMessage, 'id' | 'role'>) {
    window.clearTimeout(replyTimer)
    sampleThinking.value = true
    replyTimer = window.setTimeout(() => {
      sampleThinking.value = false
      push({ role: 'assistant', ...build() })
    }, 550)
  }

  function startSample() {
    exitSample()
    const wf = createSampleWorkflow()
    push({ role: 'user', text: `${wf.profile}。请帮我做健康评估并生成管理方案。` })
    reply(() => ({ text: '我已整理张女士的情况，下面是评估要点和管理方案初稿：', workflow: wf }))
  }

  function sendSample(text = sampleDraft.value) {
    const body = text.trim()
    if (!body || sampleThinking.value) return
    push({ role: 'user', text: body })
    sampleDraft.value = ''
    reply(() => {
      if (/调整/.test(body)) {
        const wf = createSampleWorkflow()
        wf.plan = [
          { label: '饮食', value: '先从每周减少 2 次外卖开始，逐步降低盐分' },
          { label: '运动', value: '改为每周 2 次、每次 15 分钟散步，适应后再加量' },
          { label: '监测', value: '每天晨起记录一次血压，每周汇总趋势' },
        ]
        return { text: '已按你的意见调整示例方案：', workflow: wf }
      }
      return {
        text: '当前是示例患者体验，这里的内容不会写入真实档案。退出示例后，可以直接向我提问。',
        actions: [{ kind: 'exit-sample', label: '退出示例' }],
      }
    })
  }

  function advanceWorkflow(messageId: number) {
    const wf = sampleMessages.value.find((m) => m.id === messageId)?.workflow
    if (!wf) return
    wf.stage = wf.stage === 'plan' ? 'followup' : 'done'
    if (wf.stage === 'done') {
      reply(() => ({
        text: '示例体验完成。接下来可以开始管理你自己的患者。',
        actions: [
          ...(step.value === 1 ? [{ kind: 'create-team' as const, label: '创建我的健管组' }] : []),
          { kind: 'exit-sample', label: '返回引导' },
        ],
      }))
    }
  }

  function exitSample() {
    window.clearTimeout(replyTimer)
    sampleThinking.value = false
    sampleMessages.value = []
    sampleDraft.value = ''
  }

  onBeforeUnmount(() => window.clearTimeout(replyTimer))

  return {
    teams,
    pool,
    mine,
    step,
    claim,
    inSample,
    sampleMessages,
    sampleThinking,
    sampleDraft,
    startSample,
    sendSample,
    advanceWorkflow,
    exitSample,
  }
}
