// @vitest-environment happy-dom
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import { useLms } from '../lms.js'
import { api } from '../api/http.js'

vi.mock('../api/http.js', () => ({
    api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() }
}))

const reader = { id: 1, role: 'ROLE_USER' }
const librarian = { id: 2, role: 'ROLE_ADMIN' }
const book = { id: 24 }
const loan = { id: 41, bookId: 24, userId: 1, status: 'borrowed', renewalCount: 0 }
const hold = { ...loan, id: 42, status: 'awaiting_pickup', reservationExpiryDate: '2099-12-31' }
const other = { ...loan, id: 40, userId: 7 }
let pinia, records

beforeEach(() => {
    vi.useFakeTimers()
    pinia = createPinia()
    setActivePinia(pinia)
    records = []
    vi.mocked(api.get)
        .mockReset()
        .mockImplementation(async (url) => {
            if (url === '/api/records') return { data: records }
            if (url === '/api/books/search') return { data: { content: [book] } }
            return { data: [] }
        })
    vi.mocked(api.post).mockReset().mockResolvedValue({ data: {} })
    vi.mocked(api.put).mockReset().mockResolvedValue({ data: {} })
    vi.mocked(api.delete).mockReset().mockResolvedValue({ data: {} })
})
afterEach(() => {
    disposePinia(pinia)
    vi.useRealTimers()
})

describe('流通写入与数据更新', () => {
    it('同书多借阅精确归还所选记录，拒绝重复提交，不读取用户或分析', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.borrowRecords = [other, loan]
        records = [other, { ...loan, status: 'returned', returnDate: '2026-10-20' }]
        const result = s.handleReturn(loan.id)
        expect(s.circulationBusy).toBe(true)
        expect(await s.handleReturn(loan.id)).toBe(false)
        expect(await result).toBe(true)
        expect(s.circulationBusy).toBe(false)
        expect(api.post).toHaveBeenCalledWith('/api/records/41/return')
        expect(s.borrowRecords).toEqual(records)
        expect(await s.handleReturn(loan.id)).toBe(false)
        expect(api.post).toHaveBeenCalledTimes(1)
        expect(
            vi
                .mocked(api.get)
                .mock.calls.map(([url]) => url)
                .sort()
        ).toEqual(['/api/books/search', '/api/records'])
    })

    it('待取只准本人，公共库存为零时仍按记录号取书', async () => {
        const s = useLms()
        s.currentUser = reader
        s.books = [{ ...book, available: 0 }]
        records = [hold, { ...hold, userId: 7, id: 44 }]
        await s.loadRecords()
        expect(s.borrowRecords).toEqual([hold])
        expect(s.awaitingPickups).toEqual([hold])
        expect(s.myReservationCount).toBe(1)
        expect(await s.handleReturn(hold.id)).toBe(false)
        expect(await s.handlePickup(44)).toBe(false)
        expect(await s.handleBorrow(book)).toBe(false)
        expect(await s.handleReserve(book)).toBe(false)
        records = [{ ...loan, id: 42 }]
        expect(await s.handlePickup(42)).toBe(true)
        expect(await s.handlePickup(42)).toBe(false)
        expect(vi.mocked(api.post).mock.calls).toEqual([['/api/records/42/pickup']])
        expect(s.myBorrowCount).toBe(1)
        expect(s.awaitingPickups).toEqual([])
    })

    it('管理员也不能代替他人取书，不能将书号或非法内容拼到记录路径', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.borrowRecords = [loan, hold]
        expect(await s.handlePickup(hold.id)).toBe(false)
        for (const id of [null, undefined, book.id, 0, '41/return', '041', { id: 41 }]) {
            expect(await s.handleReturn(id)).toBe(false)
        }
        expect(api.post).not.toHaveBeenCalled()
    })

    it('预约按时间、记录号分别确定每本书队首，处理只转为待取', async () => {
        const s = useLms()
        s.currentUser = librarian
        const next = { ...loan, id: 34, status: 'reserved', borrowTime: '2026-12-01T08:45:00' }
        const head = { ...next, id: 97, borrowTime: '2026-12-01T08:10:00' }
        const tie = { ...head, id: 98 }
        const earlier = { ...next, bookId: 7, id: 55, borrowTime: undefined, borrowDate: '2026-12-01' }
        s.borrowRecords = [next, tie, head, earlier]
        expect(s.isReservationHead(head)).toBe(true)
        expect(s.isReservationHead(earlier)).toBe(true)
        expect(s.isReservationHead(tie)).toBe(false)
        expect(await s.handleProcessReservation(next)).toBe(false)
        records = [next, tie, { ...head, status: 'awaiting_pickup' }, earlier]
        expect(await s.handleProcessReservation(head)).toBe(true)
        expect(vi.mocked(api.post).mock.calls).toEqual([['/api/records/process-reservation/97']])
        expect(s.awaitingPickups.map((r) => r.id)).toEqual([97])
        expect(s.isReservationHead(tie)).toBe(true)
    })

    it('借阅、预约与续借只触发必要的读请求，并拒绝同时重复操作', async () => {
        const s = useLms()
        s.currentUser = reader
        records = [loan]
        const borrow = s.handleBorrow(book)
        expect(await s.handleBorrow(book)).toBe(false)
        expect(await borrow).toBe(true)
        expect(api.post).toHaveBeenCalledWith('/api/records/borrow', { bookId: book.id })
        expect(api.get).toHaveBeenCalledTimes(2)
        records = [{ ...loan, renewalCount: 1 }]
        const renew = s.handleRenew(loan)
        expect(await s.handleRenew(loan)).toBe(false)
        expect(await renew).toBe(true)
        expect(vi.mocked(api.put).mock.calls).toEqual([['/api/records/renew/41']])
        expect(s.borrowRecords[0].renewalCount).toBe(1)
        expect(api.get).toHaveBeenCalledTimes(3)
        const reserve = s.handleReserve({ id: 25 })
        expect(await s.handleReserve({ id: 25 })).toBe(false)
        expect(await reserve).toBe(true)
        expect(api.post).toHaveBeenCalledWith('/api/records/reserve', { bookId: 25 })
        expect(api.post).toHaveBeenCalledTimes(2)
        expect(api.get).toHaveBeenCalledTimes(4)
    })

    it('服务端拒绝操作时不提示成功，操作成功但重新读取失败时禁止重复提交', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.borrowRecords = [loan]
        records = [loan]
        vi.mocked(api.post).mockRejectedValueOnce({ response: { status: 409, data: { message: 'conflict' } } })
        expect(await s.handleReturn(loan.id)).toBe(false)
        expect(s.toasts.at(-1)).toMatchObject({ type: 'error', text: 'conflict' })
        expect(s.circulationBusy).toBe(false)
        vi.mocked(api.get).mockRejectedValueOnce(new Error('offline'))
        expect(await s.handleReturn(loan.id)).toBe(true)
        expect(s.loadError).not.toBe('')
        expect(await s.handleReturn(loan.id)).toBe(false)
        await s.fetchAllData()
        expect(s.loadError).toBe('')
        expect(api.post).toHaveBeenCalledTimes(2)
    })

    it('写入回包丢失后重新核对服务端记录，不自动重放或继续归还同书下一条', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.borrowRecords = [other, loan]
        records = [other, { ...loan, status: 'returned' }]
        vi.mocked(api.post).mockRejectedValueOnce(new Error('lost response'))
        expect(await s.handleReturn(loan.id)).toBe(false)
        expect(s.borrowRecords).toEqual(records)
        expect(await s.handleReturn(loan.id)).toBe(false)
        expect(vi.mocked(api.post).mock.calls).toEqual([['/api/records/41/return']])
    })

    it('打开分析页和初次挂载并发执行时不会重复请求图表', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.currentPage = 'analysis'
        await s.fetchAllData()
        expect(api.get).toHaveBeenCalledTimes(8)
    })

    it('旧写入成功不得刷新新账户、弹提示或释放新操作锁', async () => {
        const s = useLms()
        s.currentUser = librarian
        s.borrowRecords = [loan]
        /** @type {(value: unknown) => void} */
        let finish
        vi.mocked(api.post).mockReturnValueOnce(
            new Promise((resolve) => {
                finish = resolve
            })
        )
        const old = s.handleReturn(loan.id)
        await s.handleLogout()
        s.currentUser = reader
        s.circulationBusy = true
        finish({ data: {} })
        expect(await old).toBe(false)
        expect(s.circulationBusy).toBe(true)
        expect(api.get).not.toHaveBeenCalled()
        expect(s.toasts).toEqual([])
    })
})

describe('角色与页面请求最小化', () => {
    it('超级管理员编辑保留原用户名，不复用密码，不编辑或重复停用已停用用户', async () => {
        const s = useLms()
        s.currentUser = { id: 5, role: 'SUPERADMIN' }
        const account = { id: 22, username: 'original', name: 'reader', role: 'ROLE_USER', email: 'reader@example.invalid' }
        s.users = [account]
        s.openUserModal(account)
        s.currentUserForm.username = 'renamed'
        s.currentUserForm.name = 'updated'
        await s.handleSaveUser()
        expect(api.put).toHaveBeenCalledWith('/api/users/22', { ...account, name: 'updated', role: 'user' })
        expect(api.get).toHaveBeenCalledTimes(1)
        expect(s.currentUserForm.username).toBe('')
        s.openUserModal({ ...account, disabled: true })
        expect(s.isModalOpen).toBe(false)
        await s.handleDeleteUser({ ...account, disabled: true })
        expect(api.delete).not.toHaveBeenCalled()
    })

    it.each(['user', 'ROLE_USER', '', null, 'ROLE_ROLE_ADMIN', 'ROLE_SUPERADMIN ', 'adROLE_min', 'staff', 7])(
        '未授权值 %s 无管理能力，列表只存本人数据',
        async (role) => {
            const s = useLms()
            s.currentUser = { id: 1, role }
            records = [loan, other]
            expect(s.isAdmin).toBe(false)
            expect(s.isSuperAdmin).toBe(false)
            expect(s.visiblePages.map((p) => p.id)).not.toContain('manageBorrow')
            s.currentPage = 'analysis'
            await s.fetchAllData()
            await s.loadUsers()
            await s.fetchAuditLogs()
            await s.handleSaveUser()
            await s.handleSaveBook()
            await s.handleExportAnalysis('popular-books', 'sample.xlsx')
            expect(s.borrowRecords).toEqual([loan])
            expect(await s.handleReturn(loan.id)).toBe(false)
            expect(api.post).not.toHaveBeenCalled()
            expect(api.get).toHaveBeenCalledTimes(2)
        }
    )

    it('管理员首页只取两种核心数据与低库存，分析异常异步隔离，用户页仅超级管理员按需请求', async () => {
        const s = useLms()
        s.currentUser = librarian
        await s.fetchAllData()
        expect(
            vi
                .mocked(api.get)
                .mock.calls.map(([url]) => url)
                .sort()
        ).toEqual(['/api/books/low-stock', '/api/books/search', '/api/records'])
        vi.mocked(api.get).mockClear()
        vi.mocked(api.get)
            .mockRejectedValueOnce(new Error('chart unavailable'))
            .mockReturnValueOnce(new Promise(() => {}))
        s.currentPage = 'analysis'
        await Promise.resolve()
        expect(api.get).toHaveBeenCalledTimes(6)
        expect(s.loadError).not.toBe('')
        expect(s.isLoading).toBe(false)
        s.currentPage = 'manageUsers'
        await s.loadUsers()
        expect(api.get).toHaveBeenCalledTimes(6)
        s.currentPage = 'manageBorrow'
        expect(s.loadError).toBe('')
        s.borrowRecords = [loan]
        expect(await s.handleReturn(loan.id)).toBe(true)
        expect(api.get).toHaveBeenCalledTimes(8)
        s.currentUser = { id: 3, role: 'ROLE_SUPERADMIN' }
        s.currentPage = 'manageUsers'
        expect(api.get).toHaveBeenLastCalledWith('/api/users/search', expect.objectContaining({ params: expect.anything() }))
    })
})
