// 本地联调用的静态服务器：托管 app/dist（SPA 兜底）+ 把 /api 反代到线上后端并注入 Bearer。
//
// 用途：原生 APK 的户型图页用 WebView 承载 web 3D（`/apk/floorplan?embed=1`），
// 改 web 代码后要装机验证，又不能每次都部署到服务器——于是本地起这个服务，
// 手机通过 `adb reverse tcp:5199 tcp:5199` 访问 127.0.0.1:5199。
//
// 用法：
//   TOKEN=<登录 token> node scripts/fp-embed-server.mjs app/dist            # 默认 5199
//   PORT=6000 TOKEN=... UPSTREAM=https://hal.idot.fun:88 node scripts/fp-embed-server.mjs app/dist
import http from 'node:http'
import https from 'node:https'
import fs from 'node:fs'
import path from 'node:path'

const root = path.resolve(process.argv[2] || 'app/dist')
const port = Number(process.env.PORT || 5199)
const upstream = new URL(process.env.UPSTREAM || 'https://hal.idot.fun:88')
const token = (process.env.TOKEN || '').trim()

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.glb': 'model/gltf-binary',
  '.gltf': 'model/gltf+json',
  '.hdr': 'application/octet-stream',
  '.wasm': 'application/wasm',
  '.ktx2': 'application/octet-stream',
}

function proxyApi(req, res) {
  const target = new URL(req.url, upstream)
  const headers = { ...req.headers, host: upstream.host }
  if (token) headers.authorization = `Bearer ${token}`
  const client = target.protocol === 'https:' ? https : http
  const up = client.request(
    { protocol: target.protocol, hostname: target.hostname, port: target.port, path: target.pathname + target.search, method: req.method, headers },
    (r) => {
      res.writeHead(r.statusCode || 502, r.headers)
      r.pipe(res)
    },
  )
  up.on('error', (e) => {
    res.writeHead(502, { 'content-type': 'text/plain; charset=utf-8' })
    res.end(`upstream error: ${e.message}`)
  })
  req.pipe(up)
}

http
  .createServer((req, res) => {
    if (req.url.startsWith('/api') || req.url.startsWith('/ws') || req.url.startsWith('/static')) {
      proxyApi(req, res)
      return
    }
    const clean = decodeURIComponent(req.url.split('?')[0]).replace(/\.\./g, '')
    let file = path.join(root, clean)
    if (!file.startsWith(root)) {
      res.writeHead(403).end('forbidden')
      return
    }
    if (!fs.existsSync(file) || fs.statSync(file).isDirectory()) {
      // 目录 → index.html；无扩展名 → SPA 兜底
      if (path.extname(clean)) {
        res.writeHead(404).end('not found')
        return
      }
      file = path.join(root, 'index.html')
    }
    let body
    try {
      body = fs.readFileSync(file)
    } catch {
      // 构建期间 dist 会被清空，这里不能抛错（抛错会整个进程退出）
      res.writeHead(503, { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store' }).end('building')
      return
    }
    res.writeHead(200, {
      'content-type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
      'cache-control': 'no-store',
    })
    res.end(body)
  })
  .listen(port, '0.0.0.0', () => {
    console.log(`fp-embed-server: http://0.0.0.0:${port}  root=${root}  upstream=${upstream.origin}  auth=${token ? 'yes' : 'no'}`)
  })
