import axios from 'axios'
import { sessionSignal, endSession, invalidateLocalSession } from './session.js'

export { SESSION_KEY } from './session.js'
const options = { baseURL: '/', timeout: 8000 }
export const api = axios.create(options)

// 同步绑定调用时的身份。注销请求只用原令牌发一次，不跟随业务请求一起取消。
api.interceptors.request.use(
    (config) => {
        const token = localStorage.getItem('token')
        if (token && config.url?.startsWith('/api/')) config.headers.Authorization = `Bearer ${token}`
        if (config.url !== '/api/auth/logout') config.signal = sessionSignal()
        return config
    },
    undefined,
    { synchronous: true }
)

// 同一会话共享轮换。旧响应及清理回调都不能修改新会话的令牌或刷新请求。
let refreshing = null
const rotatedToken = new WeakMap()
async function refresh(signal, refreshToken) {
    try {
        const { data } = await axios.post('/api/auth/refresh', { refreshToken }, { ...options, signal })
        if (signal.aborted || localStorage.getItem('refreshToken') !== refreshToken) throw new axios.CanceledError()
        if (!data?.token) throw new Error('Missing access token')
        localStorage.setItem('token', data.token)
        rotatedToken.set(signal, data.token)
        if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
    } catch (error) {
        if (!signal.aborted && localStorage.getItem('refreshToken') === refreshToken && [400, 401, 403].includes(error.response?.status))
            endSession()
        throw error
    } finally {
        if (refreshing?.signal === signal) refreshing = null
    }
}

api.interceptors.response.use(
    (response) => response,
    async (error) => {
        const original = error.config
        const signal = original?.signal
        if (
            error.response?.status !== 401 ||
            !signal ||
            signal.aborted ||
            original._retry ||
            !original.url?.startsWith('/api/') ||
            original.url.startsWith('/api/auth/')
        )
            throw error

        const refreshToken = localStorage.getItem('refreshToken')
        const token = localStorage.getItem('token')
        if (!refreshToken || !token) {
            endSession()
            throw error
        }
        original._retry = true
        // 迟到的 401 只可重用本会话轮换出的新令牌。另一标签页可能已换人，
        // 此时 storage 事件尚未送达，不能用新用户的凭据重放旧请求。
        if (original.headers.Authorization === `Bearer ${token}`) {
            if (refreshing?.signal !== signal) refreshing = { signal, promise: refresh(signal, refreshToken) }
            await refreshing.promise
        }
        if (signal.aborted) throw new axios.CanceledError()
        if (rotatedToken.get(signal) !== localStorage.getItem('token')) {
            invalidateLocalSession()
            throw new axios.CanceledError()
        }
        return api(original)
    }
)
