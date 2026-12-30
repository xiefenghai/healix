import { getToken } from '../../api/http'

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

/** 用原生 fetch，文件无权访问时只提示，不触发登录失效。 */
async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = getToken()
  const res = await fetch(path, { ...init, headers: token ? { Authorization: `Bearer ${token}` } : {} })
  const data = await res.json().catch(() => ({}))
  if (res.status === 413) throw new Error(data.message || '文件过大，请压缩后重新上传')
  if (!res.ok || (typeof data.code === 'number' && data.code !== 0)) throw new Error(data.message || '文件处理失败，请重试')
  return data.data as T
}

export function uploadMedia(file: File, threadId: string): Promise<MediaFile> {
  const form = new FormData()
  form.append('file', file)
  return call<MediaFile>(`/api/c/v1/media/upload?threadId=${encodeURIComponent(threadId)}`, { method: 'POST', body: form })
}

export function refreshMedia(fileId: string): Promise<MediaFile> {
  return call<MediaFile>(`/api/c/v1/media/${encodeURIComponent(fileId)}/url`)
}

/** 取得可直接展示的地址。本地存储返回 blob 地址，用完需释放。 */
export async function resolveMediaUrl(media: MediaFile): Promise<string> {
  if (!media.url) throw new Error('文件不存在')
  if (!media.authRequired) return media.url
  const token = getToken()
  const res = await fetch(`/api/c/v1/media/${encodeURIComponent(media.fileId)}/content`, {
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
