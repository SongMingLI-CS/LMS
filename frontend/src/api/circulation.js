import { computed, ref } from 'vue'
import { api } from './http.js'
import { sessionSignal } from './session.js'
import { t } from '../i18n'

function validId(id) {
    return (typeof id === 'number' || typeof id === 'string') && /^[1-9]\d*$/.test(String(id)) && Number.isSafeInteger(Number(id))
}

function compareReservations(a, b) {
    const timed = a.borrowTime && b.borrowTime
    const first = timed ? a.borrowTime : a.borrowDate || a.borrowTime?.slice(0, 10) || ''
    const second = timed ? b.borrowTime : b.borrowDate || b.borrowTime?.slice(0, 10) || ''
    return first.localeCompare(second) || a.id - b.id
}

export function useCirculation({ currentUser, isAdmin, queries, refreshBooks, showMessage, showError }) {
    const borrowRecords = ref([])
    const circulationBusy = ref(false)
    const mine = (record) => currentUser.value?.id != null && record.userId === currentUser.value.id
    const visible = (records) => (isAdmin.value ? records : records.filter(mine))
    const filteredRecords = computed(() => visible(borrowRecords.value))

    function loadRecords() {
        if (!currentUser.value) return Promise.resolve(false)
        return queries.read(
            'records',
            () => api.get('/api/records'),
            (rows) => {
                if (!Array.isArray(rows)) throw new Error('Invalid records response')
                borrowRecords.value = visible(rows)
            }
        )
    }

    const myLoans = computed(() => filteredRecords.value.filter((r) => mine(r) && r.status === 'borrowed'))
    const myReservations = computed(() =>
        filteredRecords.value.filter((r) => mine(r) && (r.status === 'reserved' || r.status === 'awaiting_pickup'))
    )
    const isBookBorrowedByUser = (book) => myLoans.value.some((r) => r.bookId === book.id)
    const isBookReservedByUser = (book) => myReservations.value.some((r) => r.bookId === book.id)
    const awaitingPickups = computed(() => filteredRecords.value.filter((r) => r.status === 'awaiting_pickup'))
    const pendingReservations = computed(() => filteredRecords.value.filter((r) => r.status === 'reserved').sort(compareReservations))
    const heads = computed(() => {
        const byBook = new Map()
        for (const record of pendingReservations.value) {
            if (!byBook.has(record.bookId)) byBook.set(record.bookId, record.id)
        }
        return byBook
    })
    const isReservationHead = (record) => record?.status === 'reserved' && heads.value.get(record.bookId) === record.id
    const findRecord = (id) => (validId(id) ? filteredRecords.value.find((r) => r.id === Number(id)) : undefined)

    // 写入成功与列表刷新分开判定。刷新失败后，页面重试只重新读取，不重放写入。
    async function submit(allowed, request, message, stockChanged = false) {
        if (circulationBusy.value) return false
        if (!currentUser.value || !allowed || queries.errors.records) {
            showMessage(t('toast.failed'), queries.errors.records || t('toast.operateFailed'), 'error')
            return false
        }
        const signal = sessionSignal()
        circulationBusy.value = true
        const reconcile = () => Promise.all([loadRecords(), stockChanged && refreshBooks()])
        try {
            await request()
            if (signal.aborted) return false
            showMessage(t('toast.success'), t(message))
            await reconcile()
            return !signal.aborted
        } catch (error) {
            if (signal.aborted) return false
            showError(error)
            // 响应丢失时服务端可能已提交，解除按钮锁前先更新本地记录。
            const status = error.response?.status
            if (!status || status === 404 || status === 409 || status >= 500) await reconcile()
            return false
        } finally {
            if (!signal.aborted) circulationBusy.value = false
        }
    }

    const eligibleBook = (book) => validId(book?.id) && !isBookBorrowedByUser(book) && !isBookReservedByUser(book)
    const handleBorrow = (book) =>
        submit(eligibleBook(book), () => api.post('/api/records/borrow', { bookId: book.id }), 'toast.borrow', true)
    const handleReserve = (book) => submit(eligibleBook(book), () => api.post('/api/records/reserve', { bookId: book.id }), 'toast.reserve')
    const handleRenew = (row) => {
        const record = findRecord(row?.id)
        return submit(
            record?.status === 'borrowed' && mine(record) && row.renewalCount === record.renewalCount,
            () => api.put(`/api/records/renew/${record.id}`),
            'toast.renew'
        )
    }
    const handleReturn = (recordId) => {
        const record = findRecord(recordId)
        return submit(
            isAdmin.value && record?.status === 'borrowed',
            () => api.post(`/api/records/${record.id}/return`),
            'toast.return',
            true
        )
    }
    const handlePickup = (recordId) => {
        const record = findRecord(recordId)
        return submit(
            record?.status === 'awaiting_pickup' && mine(record),
            () => api.post(`/api/records/${record.id}/pickup`),
            'toast.pickup'
        )
    }
    const handleProcessReservation = (row) => {
        const record = findRecord(row?.id)
        return submit(
            isAdmin.value && isReservationHead(record),
            () => api.post(`/api/records/process-reservation/${record.id}`),
            'toast.approve',
            true
        )
    }

    return {
        borrowRecords,
        filteredRecords,
        circulationBusy,
        pendingReservations,
        awaitingPickups,
        isReservationHead,
        myBorrowCount: computed(() => myLoans.value.length),
        myReservationCount: computed(() => myReservations.value.length),
        isBookBorrowedByUser,
        isBookReservedByUser,
        loadRecords,
        handleBorrow,
        handleReserve,
        handleRenew,
        handleReturn,
        handlePickup,
        handleProcessReservation
    }
}
