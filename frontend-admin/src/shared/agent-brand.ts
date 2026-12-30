import agentLogoUrl from '../assets/agent-logo.png'
import agentCollabHeroUrl from '../assets/agent-collab-hero.png'

export const AGENT_NAME = '健管智能体'
export const AGENT_FULL_NAME = 'Healix 健管智能体'
/** Vite 打包资源（带 hash），避免 public 直链缓存导致头像不更新 */
export const AGENT_LOGO = agentLogoUrl
/** 驾驶舱零组冷启：智能体 × 健管师协作主视觉（不含能力气泡，气泡由前端叠层） */
export const AGENT_COLLAB_HERO = agentCollabHeroUrl
export const AGENT_WELCOME =
  '你好，我是健管智能体。可以直接点「建档 / 生成方案」，或告诉我要帮谁办哪一步。'
