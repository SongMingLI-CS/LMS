// 生成 PWA 清单所需的图标（纯 Node 实现，无第三方依赖，可重复执行）
// 用法：node scripts/gen-pwa-icons.js
import { deflateSync } from 'node:zlib'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const outDir = join(root, 'public', 'pwa')
mkdirSync(outDir, { recursive: true })

const CRC_TABLE = (() => {
    const t = new Uint32Array(256)
    for (let n = 0; n < 256; n++) {
        let c = n
        for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
        t[n] = c >>> 0
    }
    return t
})()

function crc32(buf) {
    let c = 0xffffffff
    for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8)
    return (c ^ 0xffffffff) >>> 0
}

function chunk(type, data) {
    const len = Buffer.alloc(4)
    len.writeUInt32BE(data.length)
    const typeBuf = Buffer.from(type, 'ascii')
    const crcBuf = Buffer.alloc(4)
    crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])))
    return Buffer.concat([len, typeBuf, data, crcBuf])
}

function makePng(size, rgba) {
    const sig = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])
    const ihdr = Buffer.alloc(13)
    ihdr.writeUInt32BE(size, 0)
    ihdr.writeUInt32BE(size, 4)
    ihdr[8] = 8 // bit depth
    ihdr[9] = 6 // color type RGBA
    const raw = Buffer.alloc((size * 4 + 1) * size)
    for (let y = 0; y < size; y++) {
        raw[y * (size * 4 + 1)] = 0 // filter none
        rgba.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4)
    }
    return Buffer.concat([sig, chunk('IHDR', ihdr), chunk('IDAT', deflateSync(raw, { level: 9 })), chunk('IEND', Buffer.alloc(0))])
}

// 图标与页面使用同一个书脊标记。可遮罩图标的画布保持不透明。
function libraryMark(size, maskable) {
    const buf = Buffer.alloc(size * size * 4)
    const scale = maskable ? 0.57 : 0.71
    function ink(x, y) {
        x = (x - 24) / scale + 24
        y = (y - 24) / scale + 24
        if (y >= 40.75 && y < 43.25) return x >= 2 && x < 46
        if (y >= 9 && y < 39 && ((x >= 2 && x < 7) || (x >= 18 && x < 23))) return true
        if (x >= 10 && x < 15 && y >= 5 && y < 35) return true
        const dx = x - ((y - 10) * 9) / 28.5
        return (y >= 9 && y < 38 && dx >= 25 && dx < 30.5) || (y >= 7 && y < 36 && dx >= 33 && dx < 38)
    }
    for (let y = 0; y < size; y++) {
        for (let x = 0; x < size; x++) {
            let coverage = 0
            for (const a of [0.25, 0.75]) {
                for (const b of [0.25, 0.75]) {
                    if (ink(((x + a) * 48) / size, ((y + b) * 48) / size)) coverage++
                }
            }
            const pos = (y * size + x) * 4
            for (const [i, base] of [16, 59, 104].entries()) buf[pos + i] = Math.round(base + ((255 - base) * coverage) / 4)
            buf[pos + 3] = 255
        }
    }
    return buf
}

for (const [size, maskable] of [
    [192, false],
    [512, false],
    [512, true]
]) {
    const name = 'icon-' + size + (maskable ? '-maskable' : '') + '.png'
    writeFileSync(join(outDir, name), makePng(size, libraryMark(size, maskable)))
}
