<template>
    <section class="stack">
        <div class="toolbar">
            <div class="group">
                <h2>{{ $t('ui.collection') }}</h2>
                <span class="count" v-if="!s.loadingBooks">{{ $t('ui.count', { n: s.bookTotalElements }) }}</span>
            </div>
            <div class="group" v-if="s.isAdmin">
                <button class="btn secondary" @click="openImport">
                    <ion-icon name="cloud-upload-outline" />{{ $t('books.bulkImport') }}
                </button>
                <button class="btn" @click="s.openBookModal(null)"><ion-icon name="add-outline" />{{ $t('books.addNew') }}</button>
            </div>
        </div>

        <div class="panel table-panel" :aria-busy="s.loadingBooks">
            <form class="search-row" role="search" @submit.prevent="s.loadBooks(0)">
                <div class="search">
                    <ion-icon name="search-outline" aria-hidden="true" />
                    <input
                        type="search"
                        v-model="s.bookSearchQuery"
                        :aria-label="$t('ui.booksHint')"
                        :placeholder="$t('ui.booksHint')"
                        autocomplete="off"
                    />
                </div>
                <input
                    class="field subject-field"
                    v-model.trim="s.bookCategory"
                    :aria-label="$t('ui.subject')"
                    :placeholder="$t('ui.subject')"
                />
                <select class="field" v-model="s.bookSort" :aria-label="$t('ui.sort')">
                    <option value="id,asc">{{ $t('ui.byDefault') }}</option>
                    <option value="id,desc">{{ $t('ui.byNewest') }}</option>
                    <option value="available,desc">{{ $t('ui.byAvailable') }}</option>
                    <option value="title,asc">{{ $t('ui.byTitle') }}</option>
                </select>
                <button type="submit" class="btn" :disabled="s.loadingBooks">{{ $t('ui.search') }}</button>
                <button
                    type="button"
                    class="icon-btn"
                    :title="$t('ui.clearSearch')"
                    :aria-label="$t('ui.clearSearch')"
                    @click="s.clearBookSearch()"
                >
                    <ion-icon name="refresh-outline" />
                </button>
            </form>
            <div v-if="s.loadingBooks" class="progress-line" role="progressbar" :aria-label="$t('ui.loading')" />
            <table class="listing catalog-table">
                <thead>
                    <tr>
                        <th>{{ $t('books.colBook') }}</th>
                        <th>{{ $t('books.colAuthor') }}</th>
                        <th>{{ $t('books.colStock') }}</th>
                        <th>{{ $t('books.colActions') }}</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="book in s.filteredBooks" :key="book.id" :data-book="book.id">
                        <td>
                            <div class="book-row">
                                <BookCover :title="book.title" :seed="book.id" :cover="book.cover" />
                                <div class="cell-copy">
                                    <a href="#details" class="book-name" @click.prevent="preview(book)">{{ book.title }}</a>
                                    <small
                                        >{{ book.category || $t('ui.unclassified')
                                        }}<template v-if="book.publisher"> · {{ book.publisher }}</template></small
                                    >
                                </div>
                            </div>
                        </td>
                        <td>
                            <div class="cell-copy">
                                {{ book.author }}<small class="numeral">ISBN {{ book.isbn || '—' }}</small>
                            </div>
                        </td>
                        <td>
                            <span class="tag" :class="book.available > 0 ? 'ok' : 'dim'">
                                {{ book.available > 0 ? $t('books.remaining', { n: book.available }) : $t('books.outOfStock') }}
                            </span>
                            <small v-if="book.stock != null">{{ $t('ui.stockInfo', { n: book.stock }) }}</small>
                        </td>
                        <td>
                            <div class="actions">
                                <span v-if="s.isBookBorrowedByUser(book)" class="muted">{{ $t('books.alreadyBorrowed') }}</span>
                                <template v-else-if="mine.get(book.id)">
                                    <button
                                        v-if="ready(book.id)"
                                        class="btn small"
                                        :disabled="busy"
                                        :data-pickup="mine.get(book.id).id"
                                        @click="s.handlePickup(mine.get(book.id).id)"
                                    >
                                        {{ $t('ui.pick') }}
                                    </button>
                                    <span v-else class="tag amber">{{ $t('status.' + displayState(mine.get(book.id), today)) }}</span>
                                </template>
                                <button v-else-if="book.available > 0" class="btn small" :disabled="busy" @click="s.handleBorrow(book)">
                                    {{ $t('books.doBorrow') }}
                                </button>
                                <button
                                    v-else-if="book.available === 0"
                                    class="btn small secondary"
                                    :disabled="busy"
                                    @click="s.handleReserve(book)"
                                >
                                    {{ $t('books.doReserve') }}
                                </button>
                                <template v-if="s.isAdmin">
                                    <button
                                        class="icon-btn"
                                        :title="$t('common.edit')"
                                        :aria-label="$t('ui.editLabel', { title: book.title })"
                                        @click="s.openBookModal(book)"
                                    >
                                        <ion-icon name="create-outline" />
                                    </button>
                                    <button
                                        v-if="book.stock === 0"
                                        class="icon-btn destructive"
                                        :title="$t('common.delete')"
                                        :aria-label="$t('ui.deleteLabel', { title: book.title })"
                                        @click="s.handleDeleteBook(book)"
                                    >
                                        <ion-icon name="trash-outline" />
                                    </button>
                                </template>
                            </div>
                        </td>
                    </tr>
                    <tr v-if="!s.filteredBooks.length" class="empty-row">
                        <td colspan="4">
                            <UIHint :text="s.loadingBooks ? $t('ui.loading') : $t('books.empty')">
                                <button v-if="s.bookSearchQuery || s.bookCategory" class="link" @click="s.clearBookSearch()">
                                    {{ $t('ui.clearSearch') }}
                                </button>
                            </UIHint>
                        </td>
                    </tr>
                </tbody>
            </table>
            <PagerBar
                :page="s.bookPage"
                :pages="s.bookTotalPages"
                :busy="s.loadingBooks"
                :count="s.bookTotalElements"
                catalog
                @move="s.loadBooks"
            />
        </div>
    </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useLms } from '../lms'
import { displayState, useToday, type Loan } from '../utils/reading'
import BookCover from '../components/ui/BookCover.vue'
import PagerBar from '../components/ui/PagerBar.vue'
import UIHint from '../components/UIHint.vue'
const s = useLms()
const today = useToday()
const busy = computed(() => s.circulationBusy || s.loadingBooks || s.loadingRecords || !!s.readingErrors.records)
const mine = computed(() => {
    const result = new Map<number, Loan>()
    for (const row of s.filteredRecords as Loan[]) {
        if (row.userId === s.currentUser?.id && ['reserved', 'awaiting_pickup'].includes(row.status)) result.set(row.bookId, row)
    }
    return result
})
function ready(id: number) {
    const row = mine.value.get(id)
    return row?.status === 'awaiting_pickup' && row.reservationExpiryDate && row.reservationExpiryDate >= today.value
}
function preview(book) {
    s.closeModal()
    Object.assign(s.currentBook, book)
    s.modalType = 'details'
    s.isModalOpen = true
}
function openImport() {
    s.closeModal()
    s.modalType = 'importBooks'
    s.isModalOpen = true
}
</script>
