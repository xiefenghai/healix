/** 驾驶舱语音输入：采集麦克风并编码为 16kHz 单声道 16-bit PCM WAV。 */

const TARGET_RATE = 16000
const MAX_SECONDS = 60

export interface WavRecordingSession {
  stop: () => Promise<Blob>
  cancel: () => void
}

export function voiceMaxSeconds() {
  return MAX_SECONDS
}

export async function startWavRecording(): Promise<WavRecordingSession> {
  if (!navigator.mediaDevices?.getUserMedia) {
    throw new Error('当前浏览器不支持麦克风录音')
  }
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: {
      channelCount: 1,
      echoCancellation: true,
      noiseSuppression: true,
    },
  })

  const AudioCtx = window.AudioContext || (window as Window & { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
  if (!AudioCtx) {
    stream.getTracks().forEach((t) => t.stop())
    throw new Error('当前浏览器不支持音频采集')
  }

  const context = new AudioCtx()
  if (context.state === 'suspended') {
    await context.resume()
  }
  const source = context.createMediaStreamSource(stream)
  const processor = context.createScriptProcessor(4096, 1, 1)
  const mute = context.createGain()
  mute.gain.value = 0
  const chunks: Float32Array[] = []

  processor.onaudioprocess = (event) => {
    chunks.push(new Float32Array(event.inputBuffer.getChannelData(0)))
  }
  source.connect(processor)
  processor.connect(mute)
  mute.connect(context.destination)

  let closed = false
  const teardown = () => {
    if (closed) return
    closed = true
    processor.onaudioprocess = null
    try {
      processor.disconnect()
      source.disconnect()
      mute.disconnect()
    } catch {
      // already disconnected
    }
    stream.getTracks().forEach((t) => t.stop())
    void context.close()
  }

  return {
    async stop() {
      const sampleRate = context.sampleRate || TARGET_RATE
      teardown()
      const pcm = resampleTo16k(flatten(chunks), sampleRate)
      if (pcm.length < TARGET_RATE / 5) {
        throw new Error('录音太短，请重新说一遍')
      }
      return encodeWav(pcm, TARGET_RATE)
    },
    cancel() {
      teardown()
    },
  }
}

function flatten(chunks: Float32Array[]): Float32Array {
  let total = 0
  for (const chunk of chunks) total += chunk.length
  const out = new Float32Array(total)
  let offset = 0
  for (const chunk of chunks) {
    out.set(chunk, offset)
    offset += chunk.length
  }
  return out
}

function resampleTo16k(input: Float32Array, inputRate: number): Float32Array {
  if (!input.length) return input
  if (Math.abs(inputRate - TARGET_RATE) < 1) return input
  const ratio = inputRate / TARGET_RATE
  const outLength = Math.max(1, Math.round(input.length / ratio))
  const out = new Float32Array(outLength)
  for (let i = 0; i < outLength; i++) {
    const src = i * ratio
    const left = Math.floor(src)
    const right = Math.min(left + 1, input.length - 1)
    const frac = src - left
    out[i] = input[left] * (1 - frac) + input[right] * frac
  }
  return out
}

function encodeWav(samples: Float32Array, sampleRate: number): Blob {
  const dataBytes = samples.length * 2
  const buffer = new ArrayBuffer(44 + dataBytes)
  const view = new DataView(buffer)
  writeAscii(view, 0, 'RIFF')
  view.setUint32(4, 36 + dataBytes, true)
  writeAscii(view, 8, 'WAVE')
  writeAscii(view, 12, 'fmt ')
  view.setUint32(16, 16, true)
  view.setUint16(20, 1, true)
  view.setUint16(22, 1, true)
  view.setUint32(24, sampleRate, true)
  view.setUint32(28, sampleRate * 2, true)
  view.setUint16(32, 2, true)
  view.setUint16(34, 16, true)
  writeAscii(view, 36, 'data')
  view.setUint32(40, dataBytes, true)
  let offset = 44
  for (let i = 0; i < samples.length; i++, offset += 2) {
    const s = Math.max(-1, Math.min(1, samples[i]))
    view.setInt16(offset, s < 0 ? s * 0x8000 : s * 0x7fff, true)
  }
  return new Blob([buffer], { type: 'audio/wav' })
}

function writeAscii(view: DataView, offset: number, text: string) {
  for (let i = 0; i < text.length; i++) {
    view.setUint8(offset + i, text.charCodeAt(i))
  }
}
