<template>
    <section class="dashboard">
        <div class="catalog-line">
            <h1>{{ $t('ui.collection') }}</h1>
            <form role="search" class="quick-search" data-catalog-search @submit.prevent="search">
                <ion-icon name="search-outline" />
                <input type="search" :aria-label="$t('ui.booksHint')" v-model="term" :placeholder="$t('ui.booksHint')" />
                <button type="submit" class="btn">{{ $t('ui.search') }}</button>
            </form>
            <button class="link" @click="entireCatalog">
                {{ $t('ui.availableNav')
                }}<span v-if="!s.loadingBooks && !s.readingErrors.books">{{ $t('ui.count', { n: s.totalBookCount }) }}</span>
                <ion-icon name="arrow-forward-outline" />
            </button>
        </div>
        <div class="home-grid">
            <section class="ledger" :aria-busy="s.loadingRecords">
                <div class="section-head">
                    <h2>{{ $t(s.isAdmin ? 'ui.staffTasks' : 'dash.myBorrow') }}</h2>
                    <button
                        class="icon-btn"
                        type="button"
                        :title="$t('ui.refresh')"
                        :aria-label="$t('ui.refresh')"
                        :disabled="busy"
                        @click="s.fetchAllData()"
                    >
                        <ion-icon name="refresh-outline" />
                    </button>
                </div>
                <div class="scope-tabs" role="group" :aria-label="$t('records.colStatus')">
                    <button
                        v-for="tab in tabs"
                        :key="tab.key"
                        :data-scope="tab.key"
                        :aria-pressed="scope === tab.key"
                        @click="choice = tab.key"
                    >
                        {{ $t(tab.label) }} <b>{{ unknown ? '…' : tab.items.length }}</b>
                    </button>
                </div>
                <p v-if="scope === 'soon'" class="note">{{ $t('ui.dueHint') }}</p>
                <UIHint
                    v-if="!tasks.length"
                    :text="unknown ? $t(s.loadingRecords ? 'ui.loading' : 'ui.loadFailed') : $t('ui.noTasks')"
                    icon="reader-outline"
                />
                <div v-for="r in tasks" :key="r.id" class="ledger-entry" :data-task="r.id">
                    <BookCover :title="r.bookTitle" :seed="r.bookId" :cover="s.getBookById(r.bookId)?.cover" />
                    <div class="cell-copy">
                        <b>{{ r.bookTitle || $t('common.unknownBook') }}</b>
                        <small v-if="s.isAdmin">{{ r.userName || $t('ui.unknown') }} · {{ $t('ui.readerNo', { id: r.userId }) }}</small>
                        <small v-else>{{ $t('ui.recordLabel', { id: r.id }) }}</small>
                    </div>
                    <div class="when" :class="{ 'text-danger': viewState(r) === 'overdue' }">
                        <template v-if="r.status === 'borrowed'">
                            <b>{{ distance(r.dueDate) }}</b>
                            <small>{{ $t('ui.dueBy') }} {{ r.dueDate || $t('ui.missingDate') }}</small>
                        </template>
                        <template v-else-if="r.status === 'awaiting_pickup'">
                            <b>{{ $t('status.' + viewState(r)) }}</b>
                            <small>{{ $t('ui.pickBy') }} {{ r.reservationExpiryDate || $t('ui.missingDate') }}</small>
                        </template>
                        <template v-else>
                            <b>{{ $t('status.reserved') }}</b>
                            <small
                                >{{ $t('ui.requestedOn') }} {{ r.borrowDate || r.borrowTime?.slice(0, 10) || $t('ui.missingDate') }}</small
                            >
                        </template>
                    </div>
                    <div class="entry-action">
                        <button
                            v-if="s.isAdmin && r.status === 'borrowed'"
                            class="link"
                            :aria-label="$t('ui.checkInRecord', { id: r.id })"
                            :disabled="busy || unknown"
                            @click="locate(r)"
                        >
                            {{ $t('ui.checkIn') }} <ion-icon name="chevron-forward-outline" />
                        </button>
                        <button
                            v-else-if="r.userId === s.currentUser?.id && viewState(r) === 'borrowed' && r.dueDate"
                            class="btn small secondary"
                            :disabled="busy || unknown"
                            :data-renew="r.id"
                            @click="s.handleRenew(r)"
                        >
                            {{ $t('records.renew') }}
                        </button>
                        <button
                            v-else-if="r.userId === s.currentUser?.id && viewState(r) === 'awaiting_pickup' && r.reservationExpiryDate"
                            class="btn small"
                            :disabled="busy || unknown"
                            :data-pickup="r.id"
                            @click="s.handlePickup(r.id)"
                        >
                            {{ $t('ui.pick') }}
                        </button>
                        <RouterLink v-else-if="s.isAdmin" class="link" :to="{ path: '/borrow', query: { queue: r.status } }"
                            >{{ $t('ui.viewQueue') }} <ion-icon name="chevron-forward-outline"
                        /></RouterLink>
                    </div>
                </div>
                <div class="ledger-links">
                    <button v-if="tasks.length" data-open-records class="link" @click="openRecords">
                        {{ $t('ui.recordLinks.' + scope) }} <ion-icon name="arrow-forward-outline" />
                    </button>
                    <RouterLink class="link" :to="s.isAdmin ? '/borrow' : '/records'">{{
                        $t(s.isAdmin ? 'ui.goDesk' : 'ui.viewAll')
                    }}</RouterLink>
                </div>
            </section>
            <section class="home-catalog" :aria-busy="shelfLoading">
                <div class="section-head">
                    <h2>{{ $t(s.isAdmin ? 'dash.restockTitle' : filtered ? 'ui.lastSearch' : 'ui.onShelf') }}</h2>
                    <span v-if="s.isAdmin && !shelfLoading && !shelfError" class="count">{{
                        $t('ui.count', { n: s.lowStockBooks.length })
                    }}</span>
                    <RouterLink v-else-if="!s.isAdmin" class="link" to="/books">
                        {{ $t(filtered ? 'ui.lastResults' : 'ui.browseBooks') }} <ion-icon name="arrow-forward-outline" />
                    </RouterLink>
                </div>
                <p v-if="s.isAdmin && titles.length && s.lowStockBooks.length > titles.length" class="note">{{ $t('ui.lowStockHint') }}</p>
                <UIHint v-if="!titles.length" icon="library-outline" :text="shelfMessage" />
                <button class="mini-title" v-for="book in titles" :key="book.id" @click="searchTitle(book)">
                    <BookCover :seed="book.id" :title="book.title" :cover="book.cover" />
                    <span class="cell-copy"
                        ><b>{{ book.title }}</b
                        ><small>{{ book.author }}</small></span
                    >
                    <span class="quantity" :class="{ 'text-danger': book.available === 0 }">{{
                        $t(book.available ? 'books.remaining' : 'books.outOfStock', { n: book.available })
                    }}</span>
                </button>
            </section>
        </div>
    </section>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { useLms } from '../lms'
import { useToday, dayDistance, displayState, dueSoon, type Loan } from '../utils/reading'
import BookCover from '../components/ui/BookCover.vue'
import UIHint from '../components/UIHint.vue'
const s = useLms()
const { t } = useI18n()
const router = useRouter()
const term = ref('')
const today = useToday()
const choice = ref('')
const viewState = (row: Loan) => displayState(row, today.value)
const unknown = computed(() => !!s.readingErrors.records || s.loadingRecords)
const busy = computed(() => s.circulationBusy || s.loadingRecords)
const byDate = (a: Loan, b: Loan) =>
    (a.dueDate || a.reservationExpiryDate || '9999').localeCompare(b.dueDate || b.reservationExpiryDate || '9999') || a.id - b.id
const tabs = computed(() => {
    const loans: Loan[] = s.filteredRecords.filter((r) => r.status === 'borrowed').sort(byDate)
    const borrowed = { key: 'loans', label: s.isAdmin ? 'ui.allLoans' : 'ui.myLoans', items: loans }
    const late = { key: 'overdue', label: 'ui.overdue', items: loans.filter((r) => viewState(r) === 'overdue') }
    const due = { key: 'soon', label: 'ui.dueSoon', items: loans.filter((r) => dueSoon(r, today.value)) }
    const pickup = {
        key: 'awaiting_pickup',
        label: 'ui.waiting',
        items: s.awaitingPickups.filter((r) => viewState(r) === 'awaiting_pickup').sort(byDate)
    }
    const queue = { key: 'reserved', label: 'ui.reserved', items: s.pendingReservations }
    return s.isAdmin ? [late, queue, pickup, borrowed] : [borrowed, due, pickup, queue]
})
const scope = computed(() => choice.value || tabs.value.find((tab) => tab.items.length)?.key || tabs.value[0].key)
const tasks = computed<Loan[]>(() => tabs.value.find((item) => item.key === scope.value)?.items.slice(0, 6) || [])
const filtered = computed(() => !!s.bookSearchQuery || !!s.bookCategory)
const shelfLoading = computed(() => (s.isAdmin ? s.loadingLowStock : s.loadingBooks))
const shelfError = computed(() => s.readingErrors[s.isAdmin ? 'dashboard' : 'books'])
const shelfMessage = computed(() => {
    if (shelfLoading.value) return t('ui.loading')
    if (shelfError.value) return t(s.isAdmin ? 'ui.availabilityFailed' : 'ui.catalogFailed')
    return t(s.isAdmin ? 'ui.noLow' : 'books.empty')
})
const titles = computed(() => {
    if (shelfLoading.value || shelfError.value) return []
    const books = s.isAdmin ? [...s.lowStockBooks].sort((a, b) => a.available - b.available || a.id - b.id) : s.books
    return books.slice(0, 5)
})
function distance(date?: string) {
    const n = dayDistance(date, today.value)
    return n == null ? t('ui.missingDate') : n === 0 ? t('ui.dueToday') : t(n < 0 ? 'ui.overdueDays' : 'ui.daysLeft', { n: Math.abs(n) })
}
function locate(row: Loan) {
    void router.push({ path: '/borrow', query: { record: String(row.id) } })
}
function openRecords() {
    void router.push({ path: '/records', query: { filter: scope.value } })
}
function entireCatalog() {
    void s.clearBookSearch()
    void router.push('/books')
}
function search() {
    s.bookSearchQuery = term.value.trim()
    s.bookCategory = ''
    s.bookSort = 'id,asc'
    void s.loadBooks(0)
    void router.push('/books')
}
function searchTitle(book) {
    term.value = book.isbn || book.title
    search()
}
</script>
