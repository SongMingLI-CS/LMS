// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createApp, nextTick } from 'vue'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import persistedState from 'pinia-plugin-persistedstate'
import { useLms } from '../lms.js'
import router from '../router'
import { api } from '../api/http.js'
import { endSession, SESSION_KEY } from '../api/session.js'

vi.mock('../api/http.js', () => ({
    api: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() }
}))

function pending() {
    /** @type {(value: unknown) => void} */
    let resolve
    /** @type {(reason: unknown) => void} */
    let reject
    const promise = new Promise((yes, no) => {
        resolve = yes
        reject = no
    })
    return { promise, resolve, reject }
}

const first = { id: 12, name: 'operator', role: 'ROLE_SUPERADMIN' }
const second = { id: 27, name: 'reader', role: 'ROLE_USER' }
let pinia
function boot() {
    pinia = createPinia()
    pinia.use(persistedState)
    createApp({}).use(pinia)
    setActivePinia(pinia)
    return useLms()
}

beforeEach(() => {
    vi.useFakeTimers()
    localStorage.clear()
    vi.mocked(api.post).mockReset().mockResolvedValue({ data: {} })
    vi.mocked(api.get).mockReset().mockResolvedValue({ data: [] })
    vi.mocked(api.put).mockReset().mockResolvedValue({ data: {} })
})
afterEach(() => {
    disposePinia(pinia)
    vi.useRealTimers()
})

describe('共享终端会话隔离', () => {
    it('注销同步清空页面、弹窗、缓存、动态表单字段、搜索定时器，离线也回首页', async () => {
        const s = boot()
        localStorage.setItem('token', 'synthetic')
        localStorage.setItem('refreshToken', 'synthetic-rotation')
        s.currentUser = first
        await router.push('/audit')
        s.currentPage = 'auditLogs'
        await nextTick()
        s.loginForm.password = 'previous'
        s.registerForm.name = s.passwordForm.newPassword = s.resetForm.email = 'previous'
        s.usernameToVerify = s.verificationCode = s.userSearchQuery = s.bookSearchQuery = 'previous'
        s.openBookModal({ title: 'previous', privateField: 'previous' })
        s.currentUserForm.password = 'previous'
        s.selectedFile = new File(['previous'], 'previous.xlsx')
        s.importResults.errors.push('previous')
        s.auditLogs = s.borrowRecords = s.users = s.books = s.activeUsers = s.lowStockBooks = [{ id: 42 }]
        s.auditLogPage = s.userPage = s.bookPage = 4
        s.auditLogTotalPages = s.bookTotalPages = 10
        s.isVerificationStep = true
        s.toasts.push({ title: 'previous' })
        await nextTick()
        expect(localStorage.getItem(SESSION_KEY)).toContain('operator')
        const revocation = pending()
        vi.mocked(api.post).mockReturnValueOnce(revocation.promise)
        vi.mocked(api.get).mockClear()
        const logout = s.handleLogout()
        expect(api.post).toHaveBeenCalledWith('/api/auth/logout', { refreshToken: 'synthetic-rotation' })
        expect(s.currentUser).toBeNull()
        expect(s.currentPage).toBe('dashboard')
        expect(s.isModalOpen || s.isVerificationStep || s.isLoading).toBe(false)
        expect(s.selectedFile).toBeNull()
        expect(s.auditLogPage + s.userPage + s.bookPage).toBe(0)
        expect(s.auditLogTotalPages + s.bookTotalPages).toBe(2)
        expect(JSON.stringify(s.$state)).not.toContain('previous')
        expect(s.currentBook).not.toHaveProperty('privateField')
        for (const rows of [s.auditLogs, s.borrowRecords, s.users, s.books, s.activeUsers, s.lowStockBooks, s.toasts]) {
            expect(rows).toEqual([])
        }
        await vi.advanceTimersByTimeAsync(500)
        expect(router.currentRoute.value.path).toBe('/')
        expect(api.get).not.toHaveBeenCalled()
        for (const key of [SESSION_KEY, 'token', 'refreshToken']) expect(localStorage.getItem(key)).toBeNull()
        revocation.reject(new Error('offline'))
        await logout
        expect(s.toasts).toEqual([])
    })

    it('旧用户查询、下载、资料修改和注销响应迟到时不能覆盖新会话', async () => {
        const s = boot()
        s.currentUser = first
        const reads = pending(),
            writes = pending(),
            revocation = pending()
        vi.mocked(api.get).mockReturnValue(reads.promise)
        vi.mocked(api.put).mockReturnValue(writes.promise)
        vi.mocked(api.post).mockReturnValueOnce(revocation.promise)
        const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
        const previous = [
            s.loadRecords(),
            s.loadUsers(),
            s.loadBooks(),
            s.fetchAuditLogs(),
            s.handleExportExcel(),
            s.handleUpdateProfile(),
            s.handleLogout()
        ]
        vi.mocked(api.post).mockResolvedValueOnce({ data: { user: second, token: 'next-token' } })
        vi.mocked(api.get).mockResolvedValue({ data: [] })
        s.loginForm.username = 'reader'
        s.loginForm.password = 'temporary'
        await s.handleLogin()
        expect(s.loginForm).toEqual({ username: '', password: '' })
        expect(s.currentUser.role).toBe('user')
        s.books = [{ id: 83 }]
        reads.resolve({ data: { content: [{ id: 41 }], number: 8 } })
        writes.resolve({ data: { name: 'previous' } })
        revocation.reject(new Error('offline'))
        await Promise.all(previous)
        expect(click).not.toHaveBeenCalled()
        click.mockRestore()
        expect(s.books).toEqual([{ id: 83 }])
        expect(s.users).toEqual([])
        expect(s.auditLogs).toEqual([])
        expect(s.borrowRecords).toEqual([])
        expect(s.currentUser.name).toBe('reader')
        expect(s.profileForm.name).toBe('reader')
        expect(s.toasts).toHaveLength(1)
        expect(s.toasts[0].text).toBe('reader')
        expect(localStorage.getItem('token')).toBe('next-token')
        expect(localStorage.getItem('refreshToken')).toBeNull()
        expect(localStorage.getItem(SESSION_KEY)).not.toContain('temporary')
    })

    it('先前异步登录结果与取消后的错误不会恢复旧身份或消息', async () => {
        const s = boot()
        const lateLogin = pending(),
            lateRead = pending()
        vi.mocked(api.post).mockReturnValueOnce(lateLogin.promise)
        const login = s.handleLogin()
        endSession()
        s.currentUser = second
        lateLogin.resolve({ data: { user: first, token: 'stale' } })
        await login
        expect(s.currentUser).toEqual(second)
        expect(localStorage.getItem('token')).toBeNull()
        vi.mocked(api.get).mockReturnValueOnce(lateRead.promise)
        const read = s.loadRecords()
        endSession()
        lateRead.reject({ response: { data: { message: 'stale' } } })
        await read
        expect(s.loadError).toBe('')
        expect(s.toasts).toEqual([])
    })

    it('改密成功与认证失效复用同一清空路径，持久化只恢复允许的字段', async () => {
        localStorage.setItem('token', 'synthetic')
        localStorage.setItem(SESSION_KEY, JSON.stringify({ currentUser: { ...first, password: 'unwanted' } }))
        const s = boot()
        expect(s.isSuperAdmin).toBe(true)
        expect(s.currentUser).not.toHaveProperty('password')
        s.borrowRecords = [{ id: 1 }]
        Object.assign(s.passwordForm, { oldPassword: 'old', newPassword: 'new', confirmPassword: 'new' })
        await s.handleChangePassword()
        await nextTick()
        expect(s.currentUser).toBeNull()
        expect(s.borrowRecords).toEqual([])
        expect(s.passwordForm.newPassword).toBe('')
        expect(localStorage.getItem(SESSION_KEY)).toBeNull()
        expect(localStorage.getItem('token')).toBeNull()
    })

    it('其他标签页退出后本页同步清空且不会删除下一人的凭据', async () => {
        const s = boot()
        s.currentUser = first
        s.auditLogs = [{ id: 41 }]
        localStorage.setItem('token', 'newer-tab')
        localStorage.setItem(SESSION_KEY, JSON.stringify({ currentUser: second }))
        window.dispatchEvent(new StorageEvent('storage', { key: 'token', newValue: null }))
        await nextTick()
        expect(s.currentUser).toBeNull()
        expect(s.auditLogs).toEqual([])
        expect(localStorage.getItem('token')).toBe('newer-tab')
        expect(JSON.parse(localStorage.getItem(SESSION_KEY)).currentUser.id).toBe(second.id)
    })

    it('下载不遮挡登出，成功后移除链接并释放对象地址', async () => {
        const s = boot()
        s.currentUser = second
        const response = pending()
        vi.mocked(api.get).mockReturnValueOnce(response.promise)
        const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
        const create = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:synthetic')
        const revoke = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {})
        try {
            const download = s.handleExportExcel()
            expect(s.downloading).toBe(true)
            expect(s.isLoading).toBe(false)
            expect(await s.handleExportExcel()).toBe(false)
            response.resolve({ data: new Blob(['synthetic rows']) })
            expect(await download).toBe(true)
            expect(s.toasts.at(-1)).toMatchObject({ type: 'announcement', title: '下载已开始' })
            expect(s.downloading).toBe(false)
            expect(click).toHaveBeenCalledTimes(1)
            expect(create).toHaveBeenCalledTimes(1)
            expect(document.querySelector('a[download]')).toBeNull()
            await vi.advanceTimersByTimeAsync(1)
            expect(revoke).toHaveBeenCalledWith('blob:synthetic')
        } finally {
            vi.restoreAllMocks()
        }
    })

    it('新关键词输入后旧搜索响应立即失效，清空搜索只请求一次', async () => {
        const s = boot()
        s.currentUser = second
        const stale = pending()
        vi.mocked(api.get).mockReturnValueOnce(stale.promise)
        const previous = s.loadBooks(2)
        s.bookSearchQuery = 'new'
        stale.resolve({ data: { content: [{ id: 1 }], number: 2 } })
        await previous
        expect(s.books).toEqual([])
        await s.clearBookSearch()
        await vi.advanceTimersByTimeAsync(450)
        expect(api.get).toHaveBeenCalledTimes(2)
    })
})
