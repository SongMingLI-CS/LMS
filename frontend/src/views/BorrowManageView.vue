<template>
    <section v-if="s.isAdmin" class="stack">
        <div class="toolbar">
            <div>
                <h2>{{ $t('borrow.returnTitle') }}</h2>
                <p class="note">{{ $t('ui.deskHelp') }}</p>
            </div>
            <button class="btn secondary" :disabled="busy" @click="reload">
                <ion-icon name="refresh-outline" />{{ $t('ui.refresh') }}
            </button>
        </div>
        <div class="desk">
            <section class="panel loan-picker">
                <div class="search">
                    <ion-icon name="search-outline" />
                    <input
                        type="search"
                        data-desk-search
                        v-model="term"
                        :aria-label="$t('ui.loanSearch')"
                        :placeholder="$t('ui.loanSearch')"
                    />
                </div>
                <div class="section-head">
                    <h3>{{ $t('ui.selectLoan') }}</h3>
                    <span class="count">{{ $t('common.unitRecords', { n: loans.length }) }}</span>
                </div>
                <div class="selections">
                    <button
                        v-for="r in rows"
                        :key="r.id"
                        class="choice"
                        :aria-pressed="selectedId === r.id"
                        :data-loan="r.id"
                        :disabled="busy || !!s.readingErrors.records"
                        @click="selectedId = selectedId === r.id ? null : r.id"
                    >
                        <ion-icon :name="selectedId === r.id ? 'radio-button-on' : 'radio-button-off-outline'" />
                        <span class="cell-copy"
                            ><b>{{ titleOf(r) }}</b
                            ><small>#{{ r.id }} · {{ readerOf(r) }} · {{ $t('ui.readerNo', { id: r.userId }) }}</small></span
                        >
                        <span class="right"
                            ><LoanTag :state="displayState(r, today)" /><small>{{ r.dueDate || '—' }}</small></span
                        >
                    </button>
                    <UIHint v-if="!loans.length" :text="s.loadingRecords ? $t('ui.loading') : $t('ui.returnEmpty')" />
                </div>
                <PagerBar v-if="total > 1" :page="current" :pages="total" @move="move" />
            </section>
            <section class="panel return-slip">
                <div class="section-head">
                    <h3>{{ $t('ui.returnCheck') }}</h3>
                    <ion-icon name="receipt-outline" />
                </div>
                <div v-if="selected" data-return-summary aria-live="polite">
                    <h3>{{ titleOf(selected) }}</h3>
                    <dl class="details">
                        <dt>{{ $t('ui.recordNumber') }}</dt>
                        <dd>#{{ selected.id }}</dd>
                        <dt>{{ $t('ui.reader') }}</dt>
                        <dd>{{ readerOf(selected) }} · #{{ selected.userId }}</dd>
                        <dt>{{ $t('books.colBook') }}</dt>
                        <dd>#{{ selected.bookId }}</dd>
                        <dt>{{ $t('records.colBorrowed') }}</dt>
                        <dd>{{ selected.borrowDate || '—' }}</dd>
                        <dt>{{ $t('ui.dueBy') }}</dt>
                        <dd>{{ selected.dueDate || '—' }}</dd>
                    </dl>
                </div>
                <UIHint v-else :text="$t('ui.selectHelp')" icon="reader-outline" />
                <p class="note">{{ $t('ui.returnEffect') }}</p>
                <button
                    class="btn wide"
                    data-confirm-return
                    :disabled="!selected || busy || !!s.readingErrors.records"
                    @click="confirmLoan"
                >
                    <ion-icon name="checkmark-circle-outline" />{{ $t('borrow.confirmReturn') }}
                </button>
            </section>
        </div>

        <section class="panel queue" ref="queuePanel" tabindex="-1">
            <div class="section-head">
                <div>
                    <h3>{{ $t('ui.queue') }}</h3>
                    <p class="note">{{ $t('ui.queueInfo') }}</p>
                </div>
                <div class="segmented">
                    <button @click="held = false" :aria-pressed="!held">{{ $t('ui.reserved') }} {{ s.pendingReservations.length }}</button>
                    <button @click="held = true" :aria-pressed="held">{{ $t('ui.readyList') }} {{ s.awaitingPickups.length }}</button>
                </div>
            </div>
            <div class="queue-row" v-for="r in queueRows" :key="r.id">
                <BookCover :title="titleOf(r)" :seed="r.bookId" />
                <div class="cell-copy">
                    <b>{{ titleOf(r) }}</b
                    ><small>{{ $t('ui.bookNo', { id: r.bookId }) }} · {{ $t('ui.recordLabel', { id: r.id }) }}</small>
                </div>
                <div class="cell-copy">
                    {{ readerOf(r) }}<small>{{ $t('ui.readerNo', { id: r.userId }) }}</small>
                </div>
                <div class="cell-copy numeral">
                    {{ held ? r.reservationExpiryDate || '—' : r.borrowTime?.replace('T', ' ').slice(0, 16) || r.borrowDate || '—'
                    }}<small>{{ $t(held ? 'ui.pickBy' : 'ui.reserveTime') }}</small>
                </div>
                <LoanTag v-if="held" :state="displayState(r, today)" />
                <button
                    v-else-if="s.isReservationHead(r)"
                    class="btn small secondary"
                    :disabled="busy || !!s.readingErrors.records"
                    :data-allocate="r.id"
                    @click="s.handleProcessReservation(r)"
                >
                    {{ $t('ui.allocate') }}
                </button>
                <span v-else class="muted">{{ $t('ui.queueNext') }}</span>
            </div>
            <UIHint v-if="!queueRows.length" :text="$t('borrow.empty')" icon="checkmark-done-outline" />
            <PagerBar v-if="queueTotal > 1" :page="queuePage" :pages="queueTotal" @move="moveQueue" />
        </section>
    </section>
</template>

<script setup lang="ts">
import { ref, computed, watch, nextTick } from 'vue'
import { useI18n } from 'vue-i18n'
import { useLms } from '../lms'
import { displayState, matchesLoan, useToday, useLocalPage, type Loan } from '../utils/reading'
import UIHint from '../components/UIHint.vue'
import PagerBar from '../components/ui/PagerBar.vue'
import BookCover from '../components/ui/BookCover.vue'
import LoanTag from '../components/ui/LoanTag.vue'
const s = useLms()
const { t } = useI18n()
const today = useToday()
const props = defineProps<{ record?: string; queue?: string }>()
const queuePanel = ref<HTMLElement | null>(null)
const term = ref('')
const selectedId = ref<number | null>(null)
const held = ref(false)
const busy = computed(() => s.loadingRecords || s.circulationBusy)
const titleOf = (r: Loan) => r.bookTitle || s.getBookById(r.bookId)?.title || t('common.unknownBook')
const readerOf = (r: Loan) => r.userName || s.getUserById(r.userId)?.name || t('ui.readerNo', { id: r.userId })
const loans = computed<Loan[]>(() => s.filteredRecords.filter((r) => r.status === 'borrowed' && matchesLoan(r, term.value)))
const { rows, current, total, move } = useLocalPage(() => loans.value, 5)
const selected = computed(() => rows.value.find((r) => r.id === selectedId.value))
const {
    rows: queueRows,
    current: queuePage,
    total: queueTotal,
    move: moveQueue
} = useLocalPage<Loan>(() => (held.value ? s.awaitingPickups : s.pendingReservations), 7)
watch(held, () => moveQueue())
watch(
    [term, current, () => s.borrowRecords],
    () => {
        selectedId.value = null
    },
    { flush: 'sync' }
)
watch(term, () => move())
// A desk link locates the row. The staff member still selects and confirms it explicitly.
watch(
    () => props.record,
    (id) => {
        term.value = id && /^[1-9][0-9]{0,18}$/.test(id) ? '#' + id : ''
    },
    { immediate: true }
)
watch(
    () => props.queue,
    (key) => {
        if (key === 'reserved' || key === 'awaiting_pickup') {
            held.value = key === 'awaiting_pickup'
            nextTick(() => queuePanel.value?.focus())
        }
    },
    { immediate: true }
)
async function reload() {
    selectedId.value = null
    await s.loadRecords()
}
async function confirmLoan() {
    if (!selected.value || busy.value) return
    const id = selected.value.id
    selectedId.value = null
    await s.handleReturn(id)
}
</script>
