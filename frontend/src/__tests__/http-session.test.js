// @vitest-environment happy-dom
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import { createPinia, disposePinia, setActivePinia } from 'pinia'
import axios from 'axios'
import { api, SESSION_KEY } from '../api/http.js'
import { endSession } from '../api/session.js'
import { useLms } from '../lms.js'

const originalAdapter = api.defaults.adapter
let pinia, refresh, requests

function credentials(id) {
    localStorage.setItem(SESSION_KEY, JSON.stringify({ currentUser: { id } }))
    localStorage.setItem('token', 'access-' + id)
    localStorage.setItem('refreshToken', 'refresh-' + id)
}

beforeEach(() => {
    pinia = createPinia()
    setActivePinia(pinia)
    credentials(1)
    refresh = vi.spyOn(axios, 'post').mockRejectedValue(new Error('no refresh expected'))
    requests = []
    // 真实的 Axios 拦截器、重试和取消流程，适配器只返回合成数据。
    api.defaults.adapter = async (config) => {
        requests.push({ url: config.url, bearer: config.headers.Authorization })
        if (config.headers.Authorization !== 'Bearer rotated') {
            throw { config, response: { status: 401 } }
        }
        return { config, data: [], status: 200, statusText: 'OK', headers: {} }
    }
})
afterEach(() => {
    endSession()
    disposePinia(pinia)
    api.defaults.adapter = originalAdapter
    vi.restoreAllMocks()
})

describe('HTTP 刷新与会话切换', () => {
    it('并发 401 只轮换一次，每项最多重试一次，使用新令牌', async () => {
        refresh.mockResolvedValue({ data: { token: 'rotated', refreshToken: 'new-refresh' } })
        await Promise.all([api.get('/api/records'), api.get('/api/users/search')])
        expect(refresh).toHaveBeenCalledTimes(1)
        expect(refresh).toHaveBeenCalledWith(
            '/api/auth/refresh',
            { refreshToken: 'refresh-1' },
            expect.objectContaining({ signal: expect.anything() })
        )
        expect(requests.map((r) => r.bearer)).toEqual(['Bearer access-1', 'Bearer access-1', 'Bearer rotated', 'Bearer rotated'])
        expect(localStorage.getItem('refreshToken')).toBe('new-refresh')
    })

    it.each(['success', 'failure'])('刷新在登出后才完成 (%s)，不得写入、清除或重放下一人的请求', async (outcome) => {
        /** @type {(value: unknown) => void} */
        let resolve
        /** @type {(reason: unknown) => void} */
        let reject
        refresh.mockImplementationOnce(
            () =>
                new Promise((yes, no) => {
                    resolve = yes
                    reject = no
                })
        )
        const oldRequest = api.get('/api/records').catch((error) => error)
        await flushPromises()
        expect(refresh).toHaveBeenCalledTimes(1)
        endSession()
        credentials(2)
        if (outcome === 'success') resolve({ data: { token: 'rotated', refreshToken: 'stale' } })
        else reject({ response: { status: 401 } })
        await oldRequest
        expect(requests).toHaveLength(1)
        expect(localStorage.getItem('token')).toBe('access-2')
        expect(localStorage.getItem('refreshToken')).toBe('refresh-2')
        expect(JSON.parse(localStorage.getItem(SESSION_KEY)).currentUser.id).toBe(2)
    })

    it('旧刷新未结束时允许下一会话独立轮换', async () => {
        /** @type {(value: unknown) => void} */
        let finish
        refresh
            .mockImplementationOnce(
                () =>
                    new Promise((resolve) => {
                        finish = resolve
                    })
            )
            .mockResolvedValueOnce({ data: { token: 'rotated', refreshToken: 'next-refresh' } })
        const previous = api.get('/api/records').catch((error) => error)
        await flushPromises()
        endSession()
        credentials(2)
        await api.get('/api/records')
        finish({ data: { token: 'old' } })
        await previous
        expect(refresh).toHaveBeenCalledTimes(2)
        expect(localStorage.getItem('token')).toBe('rotated')
        expect(localStorage.getItem('refreshToken')).toBe('next-refresh')
    })

    it('另一标签页已换人而 storage 事件未送达时不以新身份重试写入', async () => {
        const s = useLms()
        s.currentUser = { id: 1, role: 'admin' }
        const first = api.post('/api/records/41/return')
        credentials(2)
        await expect(first).rejects.toBeTruthy()
        expect(requests).toEqual([{ url: '/api/records/41/return', bearer: 'Bearer access-1' }])
        expect(refresh).not.toHaveBeenCalled()
        expect(s.currentUser).toBeNull()
        expect(localStorage.getItem('token')).toBe('access-2')
    })

    it('登录、注销、公开请求的 401 不触发刷新，注销携带旧令牌', async () => {
        await expect(api.post('/login')).rejects.toBeTruthy()
        await expect(api.post('/forgot-password')).rejects.toBeTruthy()
        await useLms().handleLogout()
        expect(requests.map((r) => r.bearer)).toEqual([undefined, undefined, 'Bearer access-1'])
        expect(refresh).not.toHaveBeenCalled()
        expect(localStorage.getItem('token')).toBeNull()
    })

    it('服务器确认刷新失效时同时撤下敏感页面与令牌', async () => {
        const s = useLms()
        s.currentUser = { id: 1, role: 'admin' }
        s.borrowRecords = [{ id: 42 }]
        refresh.mockRejectedValueOnce({ response: { status: 401 } })
        await expect(api.get('/api/records')).rejects.toBeTruthy()
        expect(s.currentUser).toBeNull()
        expect(s.borrowRecords).toEqual([])
        expect(localStorage.getItem('token')).toBeNull()
        expect(localStorage.getItem(SESSION_KEY)).toBeNull()
    })

    it('刷新时服务临时不可用不会错误清退账户', async () => {
        refresh.mockRejectedValueOnce({ response: { status: 503 } })
        await expect(api.get('/api/records')).rejects.toBeTruthy()
        expect(localStorage.getItem('token')).toBe('access-1')
        expect(requests).toHaveLength(1)
    })
})
