<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import WbIcon from './WbIcon.vue'
import WbOverlay from './WbOverlay.vue'
import { patientMeta, type WbPatient, type WbTeam } from './workbench-data'

const props = defineProps<{
  open: boolean
  patients: WbPatient[]
  teams: WbTeam[]
  loading: boolean
  busy: boolean
  error: string
}>()
const emit = defineEmits<{ close: []; claim: [ids: string[], teamId: string]; createTeam: []; createArchive: [] }>()

const tagOptions = computed(() => {
  const counts = new Map<string, number>()
  for (const p of props.patients) for (const t of p.tags) counts.set(t, (counts.get(t) ?? 0) + 1)
  return [...counts].sort((a, b) => b[1] - a[1]).slice(0, 8).map(([t]) => t)
})

const selected = ref<string[]>([])
const keyword = ref('')
const tag = ref('')
const teamId = ref('')

watch(
  () => props.open,
  (open) => {
    if (!open) return
    selected.value = []
    keyword.value = ''
    tag.value = ''
    teamId.value = props.teams[0]?.id ?? ''
  },
)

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

const list = computed(() => {
  const q = keyword.value.trim()
  return props.patients.filter((p) => (!tag.value || p.tags.includes(tag.value)) && (!q || p.name.toLowerCase().includes(q.toLowerCase())))
})

const allOn = computed(() => list.value.length > 0 && list.value.every((p) => selected.value.includes(p.id)))

function toggleAll() {
  const ids = list.value.map((p) => p.id)
  selected.value = allOn.value
    ? selected.value.filter((id) => !ids.includes(id))
    : [...new Set([...selected.value, ...ids])]
}
</script>

<template>
  <WbOverlay :open="open" side title="公共池" :desc="`${patients.length} 位患者待认领`" @close="emit('close')">
    <div class="pp">
      <div v-if="!teams.length" class="pp-tip">
        <WbIcon name="info" :size="15" />
        <span>创建健管组后即可认领</span>
        <button type="button" @click="emit('createTeam')">去创建</button>
      </div>

      <p v-if="error" class="pp-error" role="alert">{{ error }}</p>

      <div v-if="patients.length" class="pp-tools">
        <label class="pp-search">
          <WbIcon name="search" :size="14" />
          <input v-model="keyword" type="search" placeholder="搜索患者姓名" aria-label="搜索公共池患者" />
        </label>
        <div v-if="tagOptions.length" class="pp-tags">
          <button type="button" :class="{ 'is-on': !tag }" @click="tag = ''">全部</button>
          <button v-for="t in tagOptions" :key="t" type="button" :class="{ 'is-on': tag === t }" @click="tag = t">
            {{ t }}
          </button>
        </div>
        <label v-if="list.length" class="pp-all">
          <input type="checkbox" :checked="allOn" @change="toggleAll" />
          全选当前 {{ list.length }} 位
        </label>
      </div>

      <ul v-if="list.length" class="pp-list">
        <li v-for="p in list" :key="p.id">
          <label :class="{ 'is-on': selected.includes(p.id) }">
            <input v-model="selected" type="checkbox" :value="p.id" />
            <span class="pp-info">
              <strong>{{ p.name }}<small v-if="patientMeta(p)">{{ patientMeta(p) }}</small></strong>
              <span v-if="p.summary && p.summary !== '待分配健管组'">{{ p.summary }}</span>
            </span>
            <span class="pp-badges">
              <em v-for="t in p.tags.slice(0, 2)" :key="t">{{ t }}</em>
            </span>
          </label>
        </li>
      </ul>
      <p v-else class="pp-empty">
        {{ patients.length ? '没有符合条件的患者' : loading ? '正在加载公共池…' : '公共池里暂时没有待认领患者' }}
      </p>
    </div>

    <template #footer>
      <template v-if="teams.length && !patients.length">
        <span class="pp-count">可以直接新建患者档案</span>
        <button type="button" class="wb-btn is-primary" @click="emit('createArchive')">新建患者档案</button>
      </template>
      <template v-else-if="teams.length">
        <select v-model="teamId" class="pp-team" aria-label="认领到健管组" :disabled="busy">
          <option v-for="t in teams" :key="t.id" :value="t.id">{{ t.name }}</option>
        </select>
        <button
          type="button"
          class="wb-btn is-primary"
          :disabled="busy || !selected.length || !teamId"
          @click="emit('claim', [...selected], teamId)"
        >
          {{ busy ? '认领中…' : `认领${selected.length ? ` ${selected.length} 位` : ''}` }}
        </button>
      </template>
      <template v-else>
        <span class="pp-count">已选 {{ selected.length }} 位</span>
        <button type="button" class="wb-btn is-primary" @click="emit('createTeam')">创建健管组后认领</button>
      </template>
    </template>
  </WbOverlay>
</template>

<style scoped>
.pp {
  display: grid;
  gap: 12px;
}

.pp-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--wb-blue-soft);
  color: #1e3a8a;
  font-size: 13px;
}

.pp-tip span {
  flex: 1;
}

.pp-tip button {
  border: 0;
  background: none;
  color: var(--wb-blue-ink);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}

.pp-tools {
  position: sticky;
  top: -4px;
  z-index: 1;
  display: grid;
  gap: 10px;
  padding: 4px 0 8px;
  background: #fff;
}

.pp-search {
  height: 36px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 10px;
  border: 1px solid var(--wb-line);
  border-radius: 8px;
  color: var(--wb-mute);
}

.pp-search:focus-within {
  border-color: var(--wb-blue);
}

.pp-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: 0;
  font: inherit;
  font-size: 13px;
  color: var(--wb-ink);
}

.pp-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.pp-tags button {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--wb-line);
  border-radius: 999px;
  background: #fff;
  color: var(--wb-sub);
  font-size: 12px;
  cursor: pointer;
}

.pp-tags button.is-on {
  border-color: var(--wb-blue);
  background: var(--wb-blue-soft);
  color: var(--wb-blue-ink);
}

.pp-all {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--wb-sub);
  cursor: pointer;
}

input[type='checkbox'] {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--wb-blue);
}

.pp-list {
  display: grid;
  gap: 6px;
  margin: -4px 0 0;
  padding: 0;
  list-style: none;
}

.pp-list label {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--wb-line);
  border-radius: 10px;
  cursor: pointer;
}

.pp-list label:hover {
  border-color: var(--wb-blue-line);
}

.pp-list label.is-on {
  border-color: var(--wb-blue);
  background: var(--wb-blue-soft);
}

.pp-info {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 2px;
}

.pp-info strong {
  font-size: 13px;
}

.pp-info small {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 400;
  color: var(--wb-mute);
}

.pp-info > span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--wb-sub);
}

.pp-badges {
  display: flex;
  gap: 4px;
}

.pp-badges em {
  padding: 1px 7px;
  border-radius: 999px;
  background: #eef2f7;
  color: #475569;
  font-style: normal;
  font-size: 11px;
  white-space: nowrap;
}

.pp-empty {
  margin: 40px 0;
  text-align: center;
  font-size: 13px;
  color: var(--wb-mute);
}

.pp-team {
  flex: 1;
  min-width: 0;
  height: 38px;
  padding: 0 10px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: var(--wb-ink);
  font: inherit;
  font-size: 13px;
}

.pp-count {
  flex: 1;
  font-size: 13px;
  color: var(--wb-sub);
}

.pp-error {
  margin: 0;
  font-size: 12px;
  color: #dc2626;
}
</style>
