import { computed, onMounted, onUnmounted, ref } from 'vue'

export type Loan = {
    id: number
    userName?: string
    userId: number
    bookId: number
    bookTitle?: string
    status: string
    borrowDate?: string
    borrowTime?: string
    dueDate?: string
    returnDate?: string
    reservationExpiryDate?: string
    renewalCount?: number
}

export function calendarDate(value = new Date()) {
    const digits = (n: number) => String(n).padStart(2, '0')
    return [value.getFullYear(), digits(value.getMonth() + 1), digits(value.getDate())].join('-')
}

// Keep the UI on the same calendar day after a tab is left open overnight.
// Dates from Spring are local date strings, never parse them as a UTC instant for display.
export function useToday() {
    const today = ref(calendarDate())
    let timer: number
    const refresh = () => {
        today.value = calendarDate()
    }
    onMounted(() => {
        timer = window.setInterval(refresh, 60000)
        window.addEventListener('focus', refresh)
    })
    onUnmounted(() => {
        window.clearInterval(timer)
        window.removeEventListener('focus', refresh)
    })
    return today
}

export function dayDistance(date: string | undefined, today: string) {
    if (!date) return null
    const days = (Date.parse(date.slice(0, 10)) - Date.parse(today)) / 86400000
    return Number.isFinite(days) ? days : null
}

export function dueSoon(row: Loan, today: string) {
    const days = dayDistance(row.dueDate, today)
    return row.status === 'borrowed' && days != null && days >= 0 && days <= 7
}

export function displayState(row: Loan, today: string) {
    if (row.status === 'borrowed' && row.dueDate && row.dueDate < today) return 'overdue'
    if (row.status === 'awaiting_pickup' && row.reservationExpiryDate && row.reservationExpiryDate < today) return 'expired'
    return row.status
}

export function matchesLoan(row: Loan, term: string) {
    const query = term.toLocaleLowerCase().trim()
    if (!query) return true
    if (query.startsWith('#')) return String(row.id) === query.slice(1)
    return [row.id, row.bookTitle, row.userName, row.userId, row.bookId].some(
        (field) => field != null && String(field).toLocaleLowerCase().includes(query)
    )
}

export function useLocalPage<T>(getRows: () => T[], size = 12) {
    const requested = ref(0)
    const total = computed(() => Math.max(1, Math.ceil(getRows().length / size)))
    const current = computed(() => Math.min(total.value - 1, requested.value))
    const rows = computed(() => getRows().slice(current.value * size, (current.value + 1) * size))
    return {
        current,
        total,
        rows,
        move: (page = 0) => {
            requested.value = Math.max(0, page)
        }
    }
}
