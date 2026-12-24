// @vitest-environment happy-dom
// 登录集成测试：挂载完整 App + 真实 router/Pinia/i18n，mock API，走通 登录→主界面→登出
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import App from '../App.vue'
import router from '../router'
import i18n from '../i18n'
import { useLms } from '../lms'
import { api } from '../api/http.js'

vi.mock('../api/http.js', () => ({
    api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
    SESSION_KEY: 'lms-session'
}))

// Release the router's app context between cases so its guards see the mounted Pinia.
enableAutoUnmount(afterEach)
const USER = { id: 1, username: 'stu001', name: '张三', email: 'stu001@mail.nwpu.edu.cn', role: 'ROLE_USER' }

async function mountApp() {
    const pinia = createPinia()
    setActivePinia(pinia)
    await router.push('/')
    const store = useLms()
    const wrapper = mount(App, { global: { plugins: [pinia, router, i18n] } })
    await flushPromises()
    return { wrapper, store }
}

describe('App 登录集成', () => {
    beforeEach(() => {
        vi.mocked(api.get).mockReset()
        vi.mocked(api.post).mockReset()
        vi.mocked(api.put).mockReset()
        vi.mocked(api.delete).mockReset()
        vi.mocked(api.get).mockResolvedValue({ data: [] })
        vi.mocked(api.post).mockImplementation((url) => {
            if (url === '/login') {
                return Promise.resolve({ data: { token: 'tk-1', refreshToken: 'rt-1', user: { ...USER } } })
            }
            return Promise.resolve({ data: {} })
        })
    })

    it('未登录渲染登录页；提交表单后进入主界面并展示用户信息', async () => {
        const { wrapper, store } = await mountApp()
        expect(wrapper.find('h2').text()).toBe('欢迎回来')

        await wrapper.find('input[type="text"]').setValue('stu001')
        await wrapper.find('input[type="password"]').setValue('pw123')
        await wrapper.find('form').trigger('submit')
        await flushPromises()
        await flushPromises()

        expect(store.currentUser.role).toBe('user')
        expect(api.post).toHaveBeenCalledWith('/login', { username: 'stu001', password: 'pw123' })
        // 已进入主界面：主导航和读者信息均可见
        expect(wrapper.text()).toContain('图书资源')
        expect(wrapper.text()).toContain('借阅记录')
        expect(wrapper.text()).toContain('你好，张三')
    })

    it('登录后可点击退出登录回到登录页', async () => {
        const { wrapper, store } = await mountApp()
        await wrapper.find('input[type="text"]').setValue('stu001')
        await wrapper.find('input[type="password"]').setValue('pw123')
        await wrapper.find('form').trigger('submit')
        await flushPromises()

        const logout = wrapper.findAll('button').find((w) => w.text().includes('退出登录'))
        expect(logout).toBeTruthy()
        await logout.trigger('click')
        await flushPromises()
        expect(store.currentUser).toBeNull()
        expect(api.post).toHaveBeenCalledWith('/api/auth/logout', { refreshToken: 'rt-1' })
        expect(wrapper.find('h2').text()).toBe('欢迎回来')
    })

    it('工作台用可操作的书单展示在借和待取，直接打开对应记录筛选', async () => {
        const { wrapper, store } = await mountApp()
        await wrapper.find('form').trigger('submit')
        await flushPromises()
        store.borrowRecords = [
            { id: 8, userId: 1, bookId: 5, bookTitle: '光学', status: 'borrowed', dueDate: '2020-04-10' },
            { id: 9, userId: 1, bookId: 4, bookTitle: '机械原理', status: 'awaiting_pickup', reservationExpiryDate: '2099-01-01' }
        ]
        await flushPromises()
        await wrapper.get('[data-scope="loans"]').trigger('click')
        expect(wrapper.get('[data-task="8"]').text()).toContain('光学')
        expect(wrapper.find('[data-task="9"]').exists()).toBe(false)
        await wrapper.get('[data-scope="awaiting_pickup"]').trigger('click')
        expect(wrapper.get('[data-task="9"]').text()).toContain('机械原理')
        expect(wrapper.find('[data-task="8"]').exists()).toBe(false)
        vi.mocked(api.get).mockResolvedValueOnce({ data: [...store.borrowRecords] })
        await wrapper.get('[data-open-records]').trigger('click')
        await flushPromises()
        expect(router.currentRoute.value.fullPath).toBe('/records?filter=awaiting_pickup')
        expect(wrapper.get('[data-filter="awaiting_pickup"]').attributes('aria-pressed')).toBe('true')
    })

    it('工作台检索清理上次分类和排序，只发一次关键字检索', async () => {
        const { wrapper, store } = await mountApp()
        await wrapper.find('form').trigger('submit')
        await flushPromises()
        store.bookCategory = '技术'
        store.bookSort = 'id,desc'
        vi.mocked(api.get).mockClear()
        const form = wrapper.get('[data-catalog-search]')
        await form.get('input').setValue(' 光学 ')
        await form.trigger('submit')
        await flushPromises()
        expect(router.currentRoute.value.path).toBe('/books')
        expect(store.bookCategory).toBe('')
        expect(vi.mocked(api.get).mock.calls.filter(([url]) => url === '/api/books/search')).toEqual([
            ['/api/books/search', { params: { q: '光学', page: 0, size: 20, sort: 'id,asc' } }]
        ])
    })

    it('馆员按逾期行进入柜台，保留记录号且不自动选中或归还', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'admin' }
        store.borrowRecords = [
            { id: 31, userId: 4, bookId: 2, bookTitle: '春潮', status: 'borrowed', dueDate: '2000-01-10' },
            { id: 32, userId: 5, bookId: 2, bookTitle: '春潮', status: 'borrowed', dueDate: '2000-01-10' },
            { id: 33, userId: 5, bookId: 2, bookTitle: '春潮', status: 'returned' }
        ]
        await flushPromises()
        expect(wrapper.get('[data-open-records]').text()).toContain('查看逾期记录')
        vi.mocked(api.get).mockImplementation(async (url) => ({ data: url === '/api/records' ? [...store.borrowRecords] : [] }))
        await router.push('/records')
        await flushPromises()
        expect(wrapper.findAll('[data-check-in]')).toHaveLength(2)
        expect(wrapper.find('[data-check-in="33"]').exists()).toBe(false)
        await wrapper.get('[data-check-in="32"]').trigger('click')
        await flushPromises()
        expect(router.currentRoute.value.fullPath).toBe('/borrow?record=32')
        expect(wrapper.findAll('[data-loan]')).toHaveLength(1)
        expect(wrapper.get('[data-loan="32"]').attributes('aria-pressed')).toBe('false')
        expect(wrapper.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        expect(api.post).not.toHaveBeenCalled()
    })
    it('读者从上次检索回到完整馆藏，清除关键词和分类，记录中没有归还入口', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'user' }
        store.bookSearchQuery = '春潮'
        store.bookCategory = '文学'
        store.borrowRecords = [{ id: 7, userId: 1, bookId: 2, bookTitle: '春潮', status: 'borrowed', dueDate: '2099-01-10' }]
        await flushPromises()
        expect(wrapper.get('.home-catalog h2').text()).toBe('上次检索')
        expect(wrapper.get('.home-catalog a').text()).toContain('查看结果')
        expect(wrapper.findAll('.dashboard button').filter((b) => b.text().includes('全部馆藏'))).toHaveLength(1)
        await wrapper.get('.catalog-line .link').trigger('click')
        await flushPromises()
        expect(router.currentRoute.value.path).toBe('/books')
        expect(store.bookSearchQuery).toBe('')
        expect(store.bookCategory).toBe('')
        vi.mocked(api.get).mockImplementation(async (url) => ({ data: url === '/api/records' ? [...store.borrowRecords] : [] }))
        await router.push('/records')
        await flushPromises()
        expect(wrapper.find('[data-check-in]').exists()).toBe(false)
        expect(wrapper.find('[data-renew="7"]').exists()).toBe(true)
    })
    it('馆藏余量请求未完成或失败时不展示旧书目，也不误报余量充足', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'admin' }
        store.lowStockBooks = [{ id: 91, title: '已过期的书单', available: 0 }]
        /** @type {(reason: unknown) => void} */
        let failRequest = (reason) => {
            throw reason
        }
        const waiting = new Promise((_, reject) => {
            failRequest = reject
        })
        vi.mocked(api.get).mockImplementation((url) => (url === '/api/books/low-stock' ? waiting : Promise.resolve({ data: [] })))
        await store.fetchAllData()
        await flushPromises()
        expect(wrapper.get('.home-catalog').attributes('aria-busy')).toBe('true')
        expect(wrapper.find('.mini-title').exists()).toBe(false)
        failRequest({ response: { status: 503 } })
        await flushPromises()
        const section = wrapper.get('.home-catalog')
        expect(section.attributes('aria-busy')).toBe('false')
        expect(section.text()).toContain('余量暂时无法读取')
        expect(section.text()).not.toContain('已过期的书单')
        vi.mocked(api.get).mockResolvedValue({ data: [] })
        await wrapper.get('.banner button').trigger('click')
        await flushPromises()
        expect(section.text()).toContain('暂无可借不足 5 本的书目')
        expect(wrapper.find('.banner').exists()).toBe(false)
    })

    it('馆员先登录，读者再借书，进入柜台时读取最新记录且仍须选中', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'admin' }
        const loan = { id: 51, userId: 4, bookId: 2, bookTitle: '新借阅', status: 'borrowed', dueDate: '2099-04-10' }
        vi.mocked(api.get).mockResolvedValueOnce({ data: [loan] })
        await router.push('/borrow?record=51')
        await flushPromises()
        expect(api.get).toHaveBeenCalledTimes(1)
        expect(api.get).toHaveBeenCalledWith('/api/records')
        expect(wrapper.get('[data-loan="51"]').attributes('aria-pressed')).toBe('false')
        expect(wrapper.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        expect(api.post).not.toHaveBeenCalled()
    })

    it('馆员归还后，读者切换到借阅记录或工作台时均看到最新状态，切筛选不重复读取', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'user' }
        const loan = { id: 72, userId: USER.id, bookId: 7, bookTitle: '月光', status: 'borrowed', dueDate: '2099-04-10' }
        store.borrowRecords = [loan]
        vi.mocked(api.get).mockResolvedValueOnce({ data: [{ ...loan, status: 'returned' }] })
        await router.push('/records')
        await flushPromises()
        expect(wrapper.find('[data-renew="72"]').exists()).toBe(false)
        expect(store.borrowRecords[0].status).toBe('returned')
        await router.push('/records?filter=returned')
        await flushPromises()
        expect(api.get).toHaveBeenCalledTimes(1)
        vi.mocked(api.get).mockResolvedValueOnce({ data: [{ ...loan, id: 74 }] })
        await router.push('/')
        await flushPromises()
        expect(wrapper.get('[data-task="74"]').text()).toContain('月光')
        expect(api.get).toHaveBeenCalledTimes(2)
    })

    it('刷新尚未结束时切换到柜台不重复请求，也不放开旧记录的归还', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'admin' }
        store.borrowRecords = [{ id: 19, userId: 9, bookId: 7, bookTitle: '旧记录', status: 'borrowed' }]
        let finish = () => {}
        const response = new Promise((resolve) => {
            finish = () => resolve({ data: [] })
        })
        vi.mocked(api.get).mockReturnValueOnce(response)
        const current = store.loadRecords()
        await router.push('/borrow')
        await flushPromises()
        expect(wrapper.get('[data-loan="19"]').attributes('disabled')).toBeDefined()
        expect(api.get).toHaveBeenCalledTimes(1)
        finish()
        await current
        await flushPromises()
        expect(wrapper.find('[data-loan]').exists()).toBe(false)
        expect(wrapper.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
    })

    it('进入柜台时记录读取失败，暂停按旧记录归还，重试后只显示当前结果', async () => {
        const { wrapper, store } = await mountApp()
        store.currentUser = { ...USER, role: 'admin' }
        store.borrowRecords = [{ id: 48, userId: 9, bookId: 7, bookTitle: '先前借阅', status: 'borrowed' }]
        vi.mocked(api.get).mockRejectedValueOnce({ response: { status: 503 } })
        await router.push('/borrow')
        await flushPromises()
        expect(wrapper.find('.banner').exists()).toBe(true)
        expect(wrapper.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        expect(wrapper.get('[data-loan="48"]').attributes('disabled')).toBeDefined()
        await wrapper.get('.toolbar .btn').trigger('click')
        await flushPromises()
        expect(wrapper.find('.banner').exists()).toBe(false)
        expect(wrapper.find('[data-loan]').exists()).toBe(false)
        expect(api.post).not.toHaveBeenCalled()
    })
})
