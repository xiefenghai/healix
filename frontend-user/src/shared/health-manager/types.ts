/** 健管师展示态：由父页面显式传入，组件不根据姓名/头像推断 */
export type HealthManagerPresence =
  | 'online'
  | 'offline'
  | 'busy'
  | 'unread'
  | 'history'
  | 'none'

export type HealthManagerDensity = 'default' | 'compact'

export type ContactButtonVariant = 'solid' | 'soft' | 'text'
export type ContactButtonSize = 'md' | 'sm'
