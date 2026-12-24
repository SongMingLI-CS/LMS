import { computed, onScopeDispose, reactive, ref, watch } from 'vue'
import { api } from './http.js'
import { sessionSignal } from './session.js'

const PAGE_SIZE = 20
const SEARCH_DEBOUNCE_MS = 300

// 每种数据只接受最后一次请求的结果。隐藏页面的加载错误不会覆盖当前页面。
export function useQueries(currentPage, errorMessage) {
    /** @type {Record<string, string>} */
    const errors = reactive({})
    const latest = reactive(new Map())
    function invalidate(key) {
        latest.delete(key)
        delete errors[key]
    }

    async function read(key, request, apply) {
        const signal = sessionSignal()
        const ticket = Symbol(key)
        latest.set(key, ticket)
        const current = () => !signal.aborted && latest.get(key) === ticket
        try {
            const { data } = await request()
            if (!current()) return false
            apply(data)
            delete errors[key]
            return true
        } catch (error) {
            if (current()) errors[key] = errorMessage(error)
            return false
        } finally {
            if (current()) latest.delete(key)
        }
    }

    const loadError = computed(() => {
        const page = currentPage.value
        const key = Object.keys(errors).find((key) => key === 'books' || key === 'records' || key === page || key.startsWith(page + '/'))
        return key ? errors[key] : ''
    })
    function reset() {
        latest.clear()
        for (const key of Object.keys(errors)) delete errors[key]
    }
    return { read, invalidate, reset, loadError, errors, pending: (key) => latest.has(key) }
}

export function useSearchPage(queries, key, url, allowed, mapRow = (row) => row) {
    const rows = ref([])
    const page = ref(0)
    const totalPages = ref(1)
    const totalElements = ref(0)
    const query = ref('')
    const unfilteredTotal = ref(0)
    const sort = ref('id,asc')
    const category = ref('')
    const loading = computed(() => queries.pending(key))
    let timer

    function load(number = 0) {
        clearTimeout(timer)
        if (!allowed.value) return Promise.resolve(false)
        const params = {
            q: query.value.trim() || undefined,
            page: Math.max(0, number),
            size: PAGE_SIZE,
            sort: sort.value,
            ...(category.value ? { category: category.value } : {})
        }
        return queries.read(
            key,
            () => api.get(url, { params }),
            (data) => {
                rows.value = (data.content || []).map(mapRow)
                page.value = data.number ?? 0
                totalPages.value = Math.max(data.totalPages ?? 1, 1)
                totalElements.value = data.totalElements ?? rows.value.length
                if (!params.q && !category.value) unfilteredTotal.value = totalElements.value
            }
        )
    }

    // 立即废弃旧响应，覆盖防抖计时尚未结束的窗口。
    watch(
        [query, sort, category],
        () => {
            clearTimeout(timer)
            queries.invalidate(key)
            if (allowed.value) timer = setTimeout(() => load(0), SEARCH_DEBOUNCE_MS)
        },
        { flush: 'sync' }
    )

    function reset() {
        query.value = category.value = ''
        sort.value = 'id,asc'
        clearTimeout(timer)
        rows.value = []
        page.value = totalElements.value = unfilteredTotal.value = 0
        totalPages.value = 1
    }

    onScopeDispose(() => clearTimeout(timer))
    return { rows, page, totalPages, totalElements, query, sort, category, loading, unfilteredTotal, load, reset }
}
