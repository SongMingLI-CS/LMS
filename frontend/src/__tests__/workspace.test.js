// @vitest-environment happy-dom
import { describe, it, expect, beforeEach, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import BookCover from '../components/ui/BookCover.vue'
import { createPinia, setActivePinia } from 'pinia'
import { useLms } from '../lms'
import { api } from '../api/http.js'
import i18n from '../i18n'
import Desk from '../views/BorrowManageView.vue'
import Books from '../views/BooksView.vue'
import Records from '../views/RecordsView.vue'
import Users from '../views/UsersView.vue'
import Modal from '../components/Modal.vue'
import Auth from '../components/AuthShell.vue'
import zh from '../i18n/locales/zh-CN.js'
import en from '../i18n/locales/en.js'

vi.mock('../api/http.js', () => ({
    api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
    SESSION_KEY: 'lms-session'
}))

beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(api.get).mockResolvedValue({ data: [] })
    vi.mocked(api.post).mockResolvedValue({ data: {} })
    vi.mocked(api.put).mockResolvedValue({ data: {} })
})

function workspace(view, page, role, records = [], books = []) {
    const pinia = createPinia()
    setActivePinia(pinia)
    const s = useLms()
    if (role) s.currentUser = { id: 10, name: '林越', role, username: 'reader' }
    s.currentPage = page
    s.borrowRecords = records
    s.books = books
    const root = mount(view, { global: { plugins: [pinia, i18n], stubs: { teleport: true } } })
    return { s, root }
}

const loan = {
    id: 100,
    bookId: 1,
    bookTitle: '春潮',
    userId: 10,
    userName: '林越',
    status: 'borrowed',
    dueDate: '2099-10-10',
    renewalCount: 0
}
const pending = { ...loan, id: 31, status: 'awaiting_pickup', reservationExpiryDate: '2099-10-11' }
const book = { id: 1, title: '春潮', isbn: '001', author: '作者', stock: 1, available: 0 }

describe('流通工作台', () => {
    it('同名书须先选中记录，核对读者后才能归还', async () => {
        const { root } = workspace(Desk, 'manageBorrow', 'admin', [loan, { ...loan, id: 101, userId: 11, userName: '林青' }])
        expect(root.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        await root.get('[data-loan="101"]').trigger('click')
        const check = root.get('[data-return-summary]').text()
        expect(check).toContain('林青')
        expect(check).toContain('101')
        expect(api.post).not.toHaveBeenCalled()
        await root.get('[data-confirm-return]').trigger('click')
        await flushPromises()
        expect(api.post).toHaveBeenCalledTimes(1)
        expect(api.post).toHaveBeenCalledWith('/api/records/101/return')
    })

    it('搜索改变或记录状态更新时撤销原选择', async () => {
        const { root, s } = workspace(Desk, 'manageBorrow', 'admin', [loan])
        await root.get('[data-loan="100"]').trigger('click')
        await root.get('[data-desk-search]').setValue('其他书目')
        expect(root.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        await root.get('[data-desk-search]').setValue('')
        await root.get('[data-loan="100"]').trigger('click')
        s.borrowRecords = []
        await flushPromises()
        expect(root.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
    })

    it('待取不依赖可借余量，取书不会再次借出', async () => {
        const { root } = workspace(Books, 'manageBooks', 'user', [pending], [book])
        await root.get('[data-pickup="31"]').trigger('click')
        await flushPromises()
        expect(api.post).toHaveBeenCalledTimes(1)
        expect(api.post).toHaveBeenCalledWith('/api/records/31/pickup')
    })

    it('本人待取、已逾期和失效记录有不同操作', async () => {
        const { root } = workspace(Records, 'records', 'user', [
            pending,
            { ...loan, dueDate: '2000-01-01' },
            { ...pending, id: 32, status: 'expired' }
        ])
        expect(root.findAll('[data-pickup]')).toHaveLength(1)
        expect(root.text()).toContain('已逾期')
        expect(root.text()).toContain('已失效')
        expect(root.find('[data-renew]').exists()).toBe(false)
        await root.get('[data-filter="awaiting_pickup"]').trigger('click')
        expect(root.findAll('tbody tr')).toHaveLength(1)
        expect(root.text()).toContain('2099-10-11')
    })

    it('同书预约按时间和记录号排序，只允许分配队首', async () => {
        const rows = [5, 3].map((id) => ({ ...loan, userId: id, status: 'reserved', id, borrowTime: '2026-01-01T10:00:00' }))
        const { root } = workspace(Desk, 'manageBorrow', 'admin', rows)
        expect(root.findAll('[data-allocate]:not(:disabled)')).toHaveLength(1)
        await root.get('[data-allocate="3"]').trigger('click')
        await flushPromises()
        expect(api.post).toHaveBeenCalledTimes(1)
        expect(api.post).toHaveBeenCalledWith('/api/records/process-reservation/3')
    })
})

describe('账号与表单', () => {
    it('登录表单允许查看输入的密码，保留标准自动填充语义', async () => {
        const { root } = workspace(Auth, 'dashboard', null)
        expect(root.get('input[autocomplete="username"]').attributes('required')).toBeDefined()
        const field = root.get('input[autocomplete="current-password"]')
        expect(field.attributes('type')).toBe('password')
        await root.get('[data-reveal]').trigger('click')
        expect(field.attributes('type')).toBe('text')
    })

    it('停用行和当前账号无停用按钮，停用行也不能编辑', async () => {
        const { root, s } = workspace(Users, 'manageUsers', 'superadmin')
        await flushPromises()
        s.users = [{ ...s.currentUser }, { id: 12, username: 's', role: 'user', disabled: true }, { id: 13, username: 'u', role: 'user' }]
        await flushPromises()
        expect(root.findAll('[data-disable-user]')).toHaveLength(1)
        expect(root.get('[data-disable-user]').attributes('data-disable-user')).toBe('13')
        expect(root.find('[data-edit-user="12"]').exists()).toBe(false)
        expect(root.text()).toContain('已停用')
    })

    it('新书库存以一次输入为准，不允许单独指定可借数', async () => {
        const { s, root } = workspace(Modal, 'manageBooks', 'admin')
        s.openBookModal(null)
        await flushPromises()
        expect(root.find('input[name="available"]').exists()).toBe(false)
        await root.get('input[name="stock"]').setValue('7')
        await s.handleSaveBook()
        const [, payload] = vi.mocked(api.post).mock.calls[0]
        expect(payload).toMatchObject({ stock: 7, available: 7 })
    })

    it('不完整的工作簿在窗口内展示逐行错误，允许重新选择', async () => {
        const { s, root } = workspace(Modal, 'manageBooks', 'admin')
        s.modalType = 'importBooks'
        s.isModalOpen = true
        s.selectedFile = new File(['fixture'], 'books.xlsx')
        vi.mocked(api.post).mockRejectedValueOnce({
            response: {
                status: 400,
                data: {
                    failed: 1,
                    success: 0,
                    errors: ['第 3 行：库存必须为整数'],
                    message: '请检查'
                }
            }
        })
        await s.handleUploadBooks()
        expect(s.isModalOpen).toBe(true)
        expect(root.text()).toContain('第 3 行：库存必须为整数')
    })

    it('英文数量在单本、零本和多本场景下表达正确', () => {
        const i = i18n.global
        const previous = i.locale.value
        try {
            i.locale.value = 'en'
            expect(i.t('ui.count', { n: 1 })).toBe('1 title')
            expect(i.t('ui.count', { n: 0 })).toBe('0 titles')
            expect(i.t('common.unitRecords', { n: 2 })).toBe('2 items')
            expect(i.t('ui.daysLeft', { n: 1 })).toBe('1 day left')
        } finally {
            i.locale.value = previous
        }
    })
    it('中英文功能键同步', () => {
        function keys(obj, prefix = '') {
            return Object.entries(obj).flatMap(([k, v]) => (typeof v === 'string' ? [prefix + k] : keys(v, prefix + k + '.')))
        }
        expect(keys(zh).sort()).toEqual(keys(en).sort())
    })
})

describe('借阅筛选与柜台入口', () => {
    it('从在借清单进入记录后，当前筛选可见且包含逾期借阅', async () => {
        const { root } = workspace(Records, 'records', 'user', [loan, { ...loan, id: 112, dueDate: '2020-01-01' }, pending])
        await root.setProps({ initialFilter: 'loans' })
        expect(root.get('[data-filter="loans"]').attributes('aria-pressed')).toBe('true')
        expect(root.findAll('[data-record]')).toHaveLength(2)
        await root.get('[data-filter="all"]').trigger('click')
        expect(root.findAll('[data-record]')).toHaveLength(3)
        root.unmount()
    })
    it('从工作台带记录号到柜台，只定位记录，核对后才可提交', async () => {
        const { root } = workspace(Desk, 'manageBorrow', 'admin', [loan, { ...loan, id: 101 }])
        await root.setProps({ record: '101' })
        expect(root.findAll('[data-loan]')).toHaveLength(1)
        expect(root.get('[data-loan="101"]').attributes('aria-pressed')).toBe('false')
        expect(root.get('[data-confirm-return]').attributes('disabled')).toBeDefined()
        expect(api.post).not.toHaveBeenCalled()
        root.unmount()
    })
})

describe('馆藏封面和记录定位', () => {
    it('短书名使用完整竖排标题，长标题和混排保留素封面', async () => {
        const root = mount(BookCover, { props: { title: '从长安到罗马' } })
        expect(root.get('.cover-caption').text()).toBe('从长安到罗马')
        await root.setProps({ title: '中国古代建筑十二讲' })
        expect(root.find('.cover-caption').exists()).toBe(false)
        await root.setProps({ title: 'API 设计' })
        expect(root.find('.cover-caption').exists()).toBe(false)
    })

    it('优先展示同站封面，外站地址不请求', async () => {
        const root = mount(BookCover, { props: { title: '草木', cover: 'https://example.invalid/cover.jpg' } })
        expect(root.find('img').exists()).toBe(false)
        await root.setProps({ cover: '/images/cover.jpg' })
        await root.get('img').trigger('error')
        expect(root.find('img').exists()).toBe(false)
        expect(root.text()).toBe('草木')
    })

    it('切换筛选后同步链接，全部清掉旧状态，返回时不重复经过各筛选', async () => {
        const router = createRouter({
            history: createMemoryHistory(),
            routes: [
                { path: '/', component: Records },
                { path: '/records', component: Records }
            ]
        })
        await router.push('/')
        await router.push('/records?filter=soon')
        const pinia = createPinia()
        setActivePinia(pinia)
        const s = useLms()
        s.currentUser = { id: 10, name: '叶青', role: 'user', username: 'test' }
        s.borrowRecords = [loan, pending]
        const root = mount(Records, { props: { initialFilter: 'soon' }, global: { plugins: [pinia, i18n, router] } })
        await root.get('[data-filter="awaiting_pickup"]').trigger('click')
        await flushPromises()
        expect(router.currentRoute.value.fullPath).toBe('/records?filter=awaiting_pickup')
        expect(root.findAll('[data-record]')).toHaveLength(1)
        await root.get('[data-filter="all"]').trigger('click')
        await flushPromises()
        expect(router.currentRoute.value.fullPath).toBe('/records')
        router.back()
        await flushPromises()
        expect(router.currentRoute.value.fullPath).toBe('/')
        root.unmount()
    })
})

describe('书目编辑冲突', () => {
    it('旧表单保留未提交内容，禁止重复覆盖，明确重新打开新版本', async () => {
        const { s, root } = workspace(Modal, 'manageBooks', 'admin')
        s.openBookModal({ ...book, version: 0 })
        s.currentBook.title = '本次未提交的改动'
        vi.mocked(api.get).mockResolvedValueOnce({ data: { content: [{ ...book, title: '其他馆员新书名', version: 1 }] } })
        vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: { code: 'STALE_BOOK' } } })
        await s.handleSaveBook()
        await flushPromises()
        expect(api.put).toHaveBeenCalledWith('/api/books/1', expect.objectContaining({ version: 0 }))
        expect(root.get('[data-book-conflict]').text()).toContain('重新打开')
        expect(root.get('input[name=title]').element).toHaveProperty('value', '本次未提交的改动')
        expect(root.get('button[type=submit]').attributes('disabled')).toBeDefined()
        await s.handleSaveBook()
        expect(api.put).toHaveBeenCalledTimes(1)
        expect(s.books[0].title).toBe('其他馆员新书名')
        s.closeModal()
        s.openBookModal(s.books[0])
        await flushPromises()
        expect(root.find('[data-book-conflict]').exists()).toBe(false)
        expect(root.get('button[type=submit]').attributes('disabled')).toBeUndefined()
        await s.handleSaveBook()
        expect(api.put).toHaveBeenLastCalledWith('/api/books/1', expect.objectContaining({ version: 1 }))
        root.unmount()
    })
    it('重复 ISBN 不锁死编辑，旧表单版本不会带入新书', async () => {
        const { s, root } = workspace(Modal, 'manageBooks', 'admin')
        s.openBookModal({ ...book, version: 3 })
        vi.mocked(api.put).mockRejectedValueOnce({ response: { status: 409, data: { message: 'ISBN 重复' } } })
        await s.handleSaveBook()
        expect(root.find('[data-book-conflict]').exists()).toBe(false)
        expect(root.get('button[type=submit]').attributes('disabled')).toBeUndefined()
        s.openBookModal(null)
        await s.handleSaveBook()
        expect(vi.mocked(api.post).mock.calls[0][1]).not.toHaveProperty('version')
        root.unmount()
    })
})

describe('筛选结果导出', () => {
    it('馆员只导出本人筛选记录，按列表顺序包含下一页，不回退到全馆导出', async () => {
        const mine = Array.from({ length: 14 }, (_, i) => ({ ...loan, id: 200 + i }))
        const { root } = workspace(Records, 'records', 'admin', [...mine, { ...loan, id: 302, userId: 45 }, pending])
        const download = root.get('[data-export-records]')
        expect(download.text()).toContain('导出全馆记录')
        await root.get('[data-mine]').trigger('click')
        expect(root.text()).toContain('个人借阅与预约记录')
        await root.get('[data-filter="borrowed"]').trigger('click')
        expect(root.findAll('[data-record]')).toHaveLength(12)
        expect(download.text()).toContain('导出筛选结果')
        expect(download.text()).toContain('14')
        vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 409 } })
        await download.trigger('click')
        await flushPromises()
        expect(api.post).toHaveBeenCalledWith(
            '/api/records/export/excel',
            { recordIds: mine.map((r) => r.id), mineOnly: true },
            { responseType: 'blob' }
        )
        expect(api.get).not.toHaveBeenCalled()
        await root.get('[data-filter="returned"]').trigger('click')
        expect(download.attributes('disabled')).toBeDefined()
        root.unmount()
    })
    it('读者搜索仅提交匹配的记录号，列表为空或过大时不下载', async () => {
        const { root, s } = workspace(Records, 'records', 'user', [loan, pending])
        const download = root.get('[data-export-records]')
        expect(download.text()).toContain('导出我的记录')
        await root.get('input[type=search]').setValue('#31')
        vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 400 } })
        await download.trigger('click')
        await flushPromises()
        expect(api.post).toHaveBeenCalledWith('/api/records/export/excel', { recordIds: [31], mineOnly: true }, { responseType: 'blob' })
        await root.get('input[type=search]').setValue('春潮')
        s.borrowRecords = Array.from({ length: 10001 }, (_, i) => ({ ...loan, id: 300 + i }))
        await flushPromises()
        expect(download.attributes('disabled')).toBeDefined()
        expect(root.text()).toContain('缩小')
        expect(api.get).not.toHaveBeenCalled()
        root.unmount()
    })
})
