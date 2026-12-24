<template>
    <section class="stack">
        <div class="toolbar">
            <div class="group">
                <h2>{{ $t(mineOnly ? 'ui.readerScope' : 'ui.staffScope') }}</h2>
                <span class="count">{{ $t('common.unitRecords', { n: filtered.length }) }}</span>
            </div>
            <div class="group">
                <button class="btn secondary" :disabled="s.loadingRecords || s.circulationBusy" @click="s.loadRecords()">
                    <ion-icon name="refresh-outline" />{{ $t('ui.refresh') }}
                </button>
                <button data-export-records class="btn" :disabled="exportDisabled" @click="download">
                    <ion-icon name="download-outline" />{{ exportLabel }}
                </button>
            </div>
        </div>
        <p v-if="overLimit" class="note" role="status">{{ $t('ui.selectionLimit') }}</p>
        <div class="panel table-panel" :aria-busy="s.loadingRecords">
            <div class="search-row compact">
                <div class="search">
                    <ion-icon name="search-outline" />
                    <input type="search" v-model="term" :placeholder="hint" :aria-label="hint" />
                </div>
                <button v-if="s.isAdmin" data-mine class="btn secondary" :aria-pressed="own" @click="own = !own">
                    <ion-icon :name="own ? 'checkbox' : 'square-outline'" />{{ $t('ui.mine') }}
                </button>
            </div>
            <div class="tabs" role="group" :aria-label="$t('records.colStatus')">
                <button v-if="state === 'loans' || state === 'soon'" :data-filter="state" aria-pressed="true" @click="selectFilter('all')">
                    {{ $t(state === 'loans' ? 'ui.allLoans' : 'ui.dueSoon') }} <ion-icon name="close-outline" />
                </button>
                <button v-for="key in states" :key="key" :data-filter="key" :aria-pressed="state === key" @click="selectFilter(key)">
                    {{ $t(key === 'all' ? 'ui.all' : 'status.' + key) }} <b>{{ counts[key] || 0 }}</b>
                </button>
            </div>
            <table class="listing record-table">
                <thead>
                    <tr>
                        <th>{{ $t('records.colBook') }}</th>
                        <th v-if="s.isAdmin">{{ $t('ui.reader') }}</th>
                        <th>{{ $t('ui.recordDetails') }}</th>
                        <th>{{ $t('ui.dateInfo') }}</th>
                        <th>{{ $t('records.colStatus') }}</th>
                        <th>{{ $t('records.colActions') }}</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="row in rows" :key="row.id" :data-record="row.id">
                        <td>
                            <div class="cell-copy">
                                <b>{{ row.bookTitle || $t('common.unknownBook') }}</b
                                ><small>{{ $t('ui.recordLabel', { id: row.id }) }}</small>
                            </div>
                        </td>
                        <td v-if="s.isAdmin">
                            <span>{{ row.userName || $t('ui.unknown') }}</span
                            ><small>#{{ row.userId || '—' }}</small>
                        </td>
                        <td>
                            <span class="numeral">{{ row.borrowDate || row.borrowTime?.slice(0, 10) || '—' }}</span>
                            <small>{{
                                $t(['borrowed', 'returned'].includes(row.status) ? 'records.colBorrowed' : 'ui.requestedOn')
                            }}</small>
                        </td>
                        <td :class="{ 'text-danger': viewState(row) === 'overdue' }">
                            <span class="numeral">{{ dateFor(row) || '—' }}</span>
                            <small v-if="dateFor(row)">{{ $t(dateLabel(row)) }}</small>
                        </td>
                        <td>
                            <LoanTag :state="viewState(row)" />
                            <small v-if="row.renewalCount">{{ $t('ui.countRenewed', { n: row.renewalCount }) }}</small>
                        </td>
                        <td>
                            <div class="actions">
                                <button
                                    v-if="isMine(row) && viewState(row) === 'borrowed' && row.dueDate"
                                    :disabled="busy"
                                    class="btn small secondary"
                                    :data-renew="row.id"
                                    @click="s.handleRenew(row)"
                                >
                                    {{ $t('records.renew') }}
                                </button>
                                <button
                                    v-else-if="isMine(row) && viewState(row) === 'awaiting_pickup' && row.reservationExpiryDate"
                                    class="btn small"
                                    :data-pickup="row.id"
                                    :disabled="busy"
                                    @click="s.handlePickup(row.id)"
                                >
                                    {{ $t('ui.pick') }}
                                </button>
                                <span v-else-if="isMine(row) && row.status === 'awaiting_pickup'" class="muted">{{
                                    $t(row.reservationExpiryDate ? 'ui.pickupExpired' : 'ui.missingDate')
                                }}</span>
                                <span v-else-if="!canCheckIn(row)" class="muted">—</span>
                                <button
                                    v-if="canCheckIn(row)"
                                    class="link"
                                    :data-check-in="row.id"
                                    :aria-label="$t('ui.checkInRecord', { id: row.id })"
                                    :disabled="busy"
                                    @click="router?.push({ path: '/borrow', query: { record: String(row.id) } })"
                                >
                                    {{ $t('ui.checkIn') }}
                                </button>
                            </div>
                        </td>
                    </tr>
                    <tr v-if="!rows.length" class="empty-row">
                        <td :colspan="s.isAdmin ? 6 : 5">
                            <UIHint
                                :text="s.loadingRecords ? $t('ui.loading') : $t(s.filteredRecords.length ? 'ui.noMatch' : 'records.empty')"
                            />
                        </td>
                    </tr>
                </tbody>
            </table>
            <PagerBar :page="current" :pages="total" :count="filtered.length" @move="move" />
        </div>
    </section>
</template>

<script setup lang="ts">
import { computed, inject, ref, watch } from 'vue'
import { routerKey } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { useLms } from '../lms'
import { dueSoon, displayState, matchesLoan, useLocalPage, useToday, type Loan } from '../utils/reading'
import UIHint from '../components/UIHint.vue'
import LoanTag from '../components/ui/LoanTag.vue'
import PagerBar from '../components/ui/PagerBar.vue'
const s = useLms()
const { t } = useI18n()
const today = useToday()
const term = ref('')
const own = ref(false)
const states = ['all', 'borrowed', 'awaiting_pickup', 'reserved', 'overdue', 'returned', 'expired']
const props = defineProps<{ initialFilter?: string }>()
const state = ref('all')
const router = inject(routerKey, null)
function selectFilter(key: string) {
    state.value = key
    if (!router) return
    const query = { ...router.currentRoute.value.query, filter: key === 'all' ? undefined : key }
    void router.replace({ query })
}
watch(
    () => props.initialFilter,
    (value) => {
        state.value = [...states, 'loans', 'soon'].includes(value) ? value : 'all'
    },
    { immediate: true }
)
const hint = computed(() => t(s.isAdmin ? 'ui.staffHint' : 'ui.recordsHint'))
const busy = computed(() => s.circulationBusy || s.loadingRecords || !!s.readingErrors.records)
const canCheckIn = (row: Loan) => s.isAdmin && row.status === 'borrowed'
const isMine = (row: Loan) => row.userId != null && row.userId === s.currentUser?.id
const viewState = (row: Loan) => displayState(row, today.value)
const matched = computed<Loan[]>(() => s.filteredRecords.filter((r) => (!own.value || isMine(r)) && matchesLoan(r, term.value)))
const counts = computed(() => {
    const summary: Record<string, number> = { all: matched.value.length }
    for (const row of matched.value) {
        const key = viewState(row)
        summary[key] = (summary[key] || 0) + 1
    }
    return summary
})
const filtered = computed(() =>
    matched.value.filter((r) => {
        if (state.value === 'loans') return r.status === 'borrowed'
        if (state.value === 'soon') return dueSoon(r, today.value)
        return state.value === 'all' || viewState(r) === state.value
    })
)
const mineOnly = computed(() => !s.isAdmin || own.value)
const hasFilter = computed(() => !!term.value.trim() || state.value !== 'all')
const selection = computed(() => own.value || hasFilter.value)
const overLimit = computed(() => selection.value && filtered.value.length > 10000)
const exportDisabled = computed(() => busy.value || s.downloading || !filtered.value.length || overLimit.value)
const exportLabel = computed(() =>
    hasFilter.value ? t('ui.exportSelection', { n: filtered.value.length }) : t(mineOnly.value ? 'ui.exportMine' : 'ui.exportLibrary')
)
function download() {
    if (exportDisabled.value) return
    // Use the complete filtered list across pages. A failed selection must never fall back to a broader GET.
    const request = selection.value ? { recordIds: filtered.value.map((row) => row.id), mineOnly: mineOnly.value } : null
    void s.handleExportExcel(request)
}
const { current, total, rows, move } = useLocalPage(() => filtered.value)
watch([term, own, state], () => move())
function dateFor(row: Loan) {
    if (row.status === 'returned') return row.returnDate
    if (row.status === 'borrowed') return row.dueDate
    return row.reservationExpiryDate
}
function dateLabel(row: Loan) {
    return row.status === 'returned' ? 'ui.returnedOn' : row.status === 'borrowed' ? 'ui.dueBy' : 'ui.pickBy'
}
</script>
