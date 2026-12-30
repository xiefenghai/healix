export const NAV_MENU_ICONS = [
  'cockpit',
  'today',
  'patients',
  'tasks',
  'chat',
  'adherence',
  'recipes',
  'evidence',
  'groups',
  'members',
  'analytics',
] as const

export type NavMenuIconName = (typeof NAV_MENU_ICONS)[number]

export function isNavMenuIcon(name?: string): name is NavMenuIconName {
  return !!name && (NAV_MENU_ICONS as readonly string[]).includes(name)
}
