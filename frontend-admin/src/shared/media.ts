import { api, apiUpload, getToken } from './http'

export type MediaKind = 'IMAGE' | 'PDF' | 'VIDEO'

export interface MediaFile {
  fileId: string
  bizType?: string
  kind: MediaKind
  name: string
  mimeType: string
  size: number
  /** 临时访问地址，文件不可用时为空 */
  url?: string | null
  expiresIn?: number | null
  /** 本地存储的地址需带登录凭证读取 */
  authRequired?: boolean
}

const MB = 1024 * 1024
const RULES: Record<MediaKind, { label: string; max: number; exts: string[]; mimes: string[] }> = {
  IMAGE: { label: '图片', max: 10, exts: ['jpg', 'jpeg', 'png', 'webp'], mimes: ['image/jpeg', 'image/png', 'image/webp'] },
  PDF: { label: 'PDF 文件', max: 20, exts: ['pdf'], mimes: ['application/pdf'] },
  VIDEO: { label: '视频', max: 50, exts: ['mp4'], mimes: ['video/mp4'] },
}
const KINDS = Object.keys(RULES) as MediaKind[]

export const MEDIA_ACCEPT = KINDS.flatMap((k) => [...RULES[k].exts.map((e) => `.${e}`), ...RULES[k].mimes]).join(',')
export const MEDIA_HINT = '支持 JPG、PNG、WEBP 图片（10MB 内）、PDF（20MB 内）和 MP4（50MB 内），也可直接粘贴截图'

export function mediaKindOf(file: File): MediaKind | null {
  const dot = file.name.lastIndexOf('.')
  const ext = dot < 0 ? '' : file.name.slice(dot + 1).toLowerCase()
  return KINDS.find((k) => (ext ? RULES[k].exts.includes(ext) : RULES[k].mimes.includes(file.type))) || null
}

/** 返回不能上传的原因，通过时返回空串。 */
export function checkMedia(file: File): string {
  const kind = mediaKindOf(file)
  if (!kind) return '仅支持 JPG、PNG、WEBP 图片，PDF 文件和 MP4 视频'
  if (!file.size) return '文件内容为空'
  const { label, max } = RULES[kind]
  return file.size > max * MB ? `${label}不能超过 ${max}MB` : ''
}

export function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < MB) return `${Math.max(1, Math.round(bytes / 1024))} KB`
  return `${(bytes / MB).toFixed(1)} MB`
}

export async function uploadMedia(file: File, peopleId: string): Promise<MediaFile> {
  try {
    const res = await apiUpload<{ data: MediaFile }>(
      `/api/b/v1/media/upload?peopleId=${encodeURIComponent(peopleId)}`,
      file,
    )
    return res.data
  } catch (e) {
    if (e instanceof Error && e.message === 'HTTP 413') throw new Error('文件过大，请压缩后重新上传')
    throw e
  }
}

export async function refreshMedia(fileId: string): Promise<MediaFile> {
  const res = await api<{ data: MediaFile }>(`/api/b/v1/media/${encodeURIComponent(fileId)}/url`)
  return res.data
}

/** 取得可直接展示的地址。本地存储返回 blob 地址，用完需释放。 */
export async function resolveMediaUrl(media: MediaFile): Promise<string> {
  if (!media.url) throw new Error('文件不存在')
  if (!media.authRequired) return media.url
  const token = getToken()
  const res = await fetch(`/api/b/v1/media/${encodeURIComponent(media.fileId)}/content`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  })
  if (!res.ok) {
    const data = await res.json().catch(() => ({}))
    throw new Error(data.message || '文件读取失败')
  }
  return URL.createObjectURL(await res.blob())
}

export function releaseMediaUrl(url?: string) {
  if (url?.startsWith('blob:')) URL.revokeObjectURL(url)
}
