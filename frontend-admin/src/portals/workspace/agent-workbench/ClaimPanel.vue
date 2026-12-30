<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import WbIcon from './WbIcon.vue'
import { patientMeta, type WbPatient, type WbTeam } from './workbench-data'

const props = defineProps<{
  patients: WbPatient[]
  teams: WbTeam[]
  loading: boolean
  busy: boolean
  error: string
  closable?: boolean
}>()
const emit = defineEmits<{
  claim: [ids: string[], teamId: string]
  archive: [team?: WbTeam]
  sample: []
  close: []
}>()

const selected = ref<string[]>([])
const keyword = ref('')
const tag = ref('')
const teamId = ref(props.teams[0]?.id ?? '')

watch(
  () => props.teams.map((t) => t.id).join(),
  (_now, before) => {
    const prev = new Set((before || '').split(','))
    const added = props.teams.find((t) => !prev.has(t.id))
    if (added) teamId.value = added.id
    else if (!props.teams.some((t) => t.id === teamId.value)) teamId.value = props.teams[0]?.id ?? ''
  },
)

watch(
  () => props.patients,
  (list) => {
    const alive = new Set(list.map((p) => p.id))
    selected.value = selected.value.filter((id) => alive.has(id))
  },
)

const tagOptions = computed(() => {
  const counts = new Map<string, number>()
  for (const p of props.patients) for (const t of p.tags) counts.set(t, (counts.get(t) ?? 0) + 1)
  return [...counts].sort((a, b) => b[1] - a[1]).slice(0, 8).map(([t]) => t)
})

watch(tagOptions, (opts) => {
  if (tag.value && !opts.includes(tag.value)) tag.value = ''
})

const list = computed(() => {
  const q = keyword.value.trim().toLowerCase()
  return props.patients.filter(
    (p) => (!tag.value || p.tags.includes(tag.value)) && (!q || p.name.toLowerCase().includes(q)),
  )
})

const selectedSet = computed(() => new Set(selected.value))
const pickedInList = computed(() => list.value.filter((p) => selectedSet.value.has(p.id)).length)
const allOn = computed(() => list.value.length > 0 && pickedInList.value === list.value.length)
const someOn = computed(() => pickedInList.value > 0 && !allOn.value)

function toggleAll() {
  const ids = list.value.map((p) => p.id)
  selected.value = allOn.value
    ? selected.value.filter((id) => !ids.includes(id))
    : [...new Set([...selected.value, ...ids])]
}

function toggle(id: string) {
  if (props.busy) return
  selected.value = selectedSet.value.has(id) ? selected.value.filter((x) => x !== id) : [...selected.value, id]
}

function archive() {
  emit('archive', props.teams.find((t) => t.id === teamId.value))
}
</script>

<template>
  <section class="cl" aria-labelledby="cl-title">
    <header class="cl-head">
      <div>
        <h2 id="cl-title">认领患者</h2>
        <p>公共池 {{ patients.length }} 位待认领</p>
      </div>
      <div class="cl-head-actions">
        <button type="button" class="wb-btn is-outline is-sm" :disabled="busy" @click="archive">新建患者档案</button>
        <button type="button" class="cl-link" :disabled="busy" @click="emit('sample')">用示例患者试试</button>
        <button
          v-if="closable"
          type="button"
          class="cl-close"
          aria-label="关闭认领患者"
          :disabled="busy"
          @click="emit('close')"
        >
          <WbIcon name="close" :size="16" />
        </button>
      </div>
    </header>

    <div class="cl-tools">
      <label class="cl-search">
        <WbIcon name="search" :size="14" />
        <input v-model="keyword" type="search" placeholder="搜索患者姓名" aria-label="搜索公共池患者" />
      </label>
      <div v-if="tagOptions.length" class="cl-tags" role="group" aria-label="按病种筛选">
        <button type="button" :class="{ 'is-on': !tag }" :aria-pressed="!tag" @click="tag = ''">全部</button>
        <button
          v-for="t in tagOptions"
          :key="t"
          type="button"
          :class="{ 'is-on': tag === t }"
          :aria-pressed="tag === t"
          @click="tag = t"
        >
          {{ t }}
        </button>
      </div>
    </div>

    <div class="cl-table">
      <table>
        <thead>
          <tr>
            <th class="cl-check">
              <input
                type="checkbox"
                aria-label="全选当前患者"
                :checked="allOn"
                :indeterminate="someOn"
                :disabled="busy || !list.length"
                @change="toggleAll"
              />
            </th>
            <th class="cl-name" scope="col">全选当前 {{ list.length }} 位</th>
            <th class="cl-meta" scope="col">性别 / 年龄</th>
            <th scope="col">病种</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="p in list"
            :key="p.id"
            :class="{ 'is-on': selectedSet.has(p.id) }"
            @click="toggle(p.id)"
          >
            <td class="cl-check">
              <input
                type="checkbox"
                :aria-label="`选择${p.name}`"
                :checked="selectedSet.has(p.id)"
                :disabled="busy"
                @click.stop
                @change="toggle(p.id)"
              />
            </td>
            <td class="cl-name">{{ p.name }}</td>
            <td class="cl-meta">{{ patientMeta(p) || '—' }}</td>
            <td>
              <span v-if="p.tags.length" class="cl-badges">
                <em v-for="t in p.tags" :key="t">{{ t }}</em>
              </span>
            </td>
          </tr>
        </tbody>
      </table>
      <p v-if="!list.length" class="cl-empty">
        {{ patients.length ? '没有符合条件的患者' : loading ? '正在加载公共池…' : '公共池里暂时没有待认领患者' }}
      </p>
    </div>

    <footer class="cl-foot">
      <span class="cl-count" aria-live="polite">已选 <b>{{ selected.length }}</b> 位</span>
      <span v-if="error" class="cl-error" role="alert">{{ error }}</span>
      <label class="cl-team">
        认领到
        <select v-model="teamId" :disabled="busy">
          <option v-for="t in teams" :key="t.id" :value="t.id">{{ t.name }}</option>
        </select>
      </label>
      <button
        type="button"
        class="wb-btn is-primary"
        :disabled="busy || !selected.length || !teamId"
        @click="emit('claim', [...selected], teamId)"
      >
        {{ busy ? '认领中…' : `认领${selected.length ? ` ${selected.length} 位` : ''}` }}
      </button>
    </footer>
  </section>
</template>

<style scoped>
.cl {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04), 0 6px 24px rgba(30, 64, 120, 0.07);
}

.cl-head {
  flex-shrink: 0;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 20px 20px 0;
}

.cl-head h2 {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  line-height: 1.3;
}

.cl-head p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--wb-mute);
}

.cl-head-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}

.cl-link {
  padding: 2px 0;
  border: 0;
  background: none;
  color: var(--wb-blue-ink);
  font-size: 13px;
  white-space: nowrap;
  cursor: pointer;
}

.cl-link:hover:not(:disabled) {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.cl-close {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: none;
  color: var(--wb-mute);
  cursor: pointer;
}

.cl-close:hover {
  background: #f1f4f8;
}

.cl-tools {
  flex-shrink: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  padding: 16px 20px 14px;
}

.cl-search {
  width: 320px;
  max-width: 100%;
  height: 36px;
  box-sizing: border-box;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border: 1px solid #dde3ec;
  border-radius: 8px;
  color: var(--wb-mute);
}

.cl-search:focus-within {
  border-color: var(--wb-blue);
  box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.12);
}

.cl-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: 0;
  background: none;
  color: var(--wb-ink);
  font: inherit;
  font-size: 13px;
}

.cl-search input::placeholder {
  color: var(--wb-mute);
}

.cl-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.cl-tags button {
  height: 32px;
  padding: 0 14px;
  border: 1px solid #dde3ec;
  border-radius: 999px;
  background: #fff;
  color: var(--wb-sub);
  font-size: 13px;
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}

.cl-tags button:hover {
  border-color: var(--wb-blue-line);
  color: var(--wb-blue-ink);
}

.cl-tags button.is-on {
  border-color: var(--wb-blue);
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
  font-weight: 600;
}

.cl-table {
  flex: 1;
  min-height: 0;
  margin: 0 12px;
  overflow: auto;
}

table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  table-layout: fixed;
}

th {
  position: sticky;
  top: 0;
  z-index: 1;
  height: 40px;
  padding: 0 8px;
  background: #f6f8fb;
  color: var(--wb-mute);
  font-size: 12px;
  font-weight: 500;
  text-align: left;
}

th:first-child {
  border-radius: 8px 0 0 8px;
}

th:last-child {
  border-radius: 0 8px 8px 0;
}

th.cl-name {
  color: #1f2937;
  font-size: 13px;
  font-weight: 600;
}

td {
  height: 44px;
  padding: 0 8px;
  border-bottom: 1px solid #eef1f5;
  font-size: 13px;
  color: var(--wb-sub);
}

tbody tr {
  cursor: pointer;
}

tbody tr:hover td {
  background: #f8fafd;
}

tbody tr.is-on td {
  background: #f0f6ff;
}

.cl-check {
  width: 24px;
  padding-left: 12px;
}

input[type='checkbox'] {
  display: block;
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--wb-blue);
  cursor: pointer;
}

.cl-name {
  width: 26%;
  padding-left: 12px;
}

td.cl-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--wb-ink);
  font-size: 14px;
  font-weight: 600;
}

.cl-meta {
  width: 13%;
  min-width: 96px;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.cl-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.cl-badges em {
  padding: 2px 8px;
  border-radius: 6px;
  background: #eef1f5;
  color: #475569;
  font-style: normal;
  font-size: 12px;
  white-space: nowrap;
}

.cl-empty {
  margin: 48px 0;
  text-align: center;
  font-size: 13px;
  color: var(--wb-mute);
}

.cl-foot {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 20px;
  border-top: 1px solid #eef1f5;
}

.cl-count {
  flex: 1;
  font-size: 13px;
  color: var(--wb-sub);
  white-space: nowrap;
}

.cl-count b {
  color: var(--wb-blue-ink);
  font-variant-numeric: tabular-nums;
}

.cl-error {
  font-size: 12px;
  color: #dc2626;
}

.cl-team {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--wb-mute);
  white-space: nowrap;
}

.cl-team select {
  width: 200px;
  height: 38px;
  padding: 0 32px 0 12px;
  border: 1px solid #d5dbe5;
  border-radius: 8px;
  outline: 0;
  appearance: none;
  background: #fff url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='16' height='16' viewBox='0 0 24 24' fill='none' stroke='%236b7280' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E") no-repeat right 10px center;
  color: var(--wb-ink);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.cl-team select:focus {
  border-color: var(--wb-blue);
}

@media (max-height: 860px) {
  .cl-head {
    padding-top: 14px;
  }

  .cl-tools {
    padding: 10px 20px;
  }

  td {
    height: 40px;
  }

  .cl-foot {
    padding: 8px 20px;
  }
}
</style>
