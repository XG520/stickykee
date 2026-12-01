// 图片压缩：长边限制 + 质量自适应，输出 JPEG Blob。
// 优先保证清晰度（1600px / 0.85 起步），仅在体积超限时逐步降质量，
// 最低质量 0.66，避免为了体积把图片压糊。
export async function compressImageBlob(file, {
  maxSize = 1600,
  quality = 0.85,
  maxBytes = 900 * 1024,
} = {}) {
  if (!file || (file.type && !file.type.startsWith('image/'))) {
    throw new Error('请选择图片文件')
  }
  const url = URL.createObjectURL(file)
  try {
    const img = await loadImage(url)
    const w0 = img.naturalWidth || img.width
    const h0 = img.naturalHeight || img.height
    if (!w0 || !h0) throw new Error('图片读取失败')
    const scale = Math.min(1, maxSize / Math.max(w0, h0))
    const w = Math.max(1, Math.round(w0 * scale))
    const h = Math.max(1, Math.round(h0 * scale))
    const canvas = document.createElement('canvas')
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d')
    ctx.imageSmoothingEnabled = true
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(img, 0, 0, w, h)
    let q = quality
    let blob = await encode(canvas, q)
    while (blob && blob.size > maxBytes && q > 0.66) {
      q = Math.max(0.66, Math.round((q - 0.06) * 100) / 100)
      blob = await encode(canvas, q)
    }
    if (!blob) throw new Error('图片压缩失败')
    return blob
  } finally {
    URL.revokeObjectURL(url)
  }
}

function loadImage(src) {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('图片读取失败'))
    img.src = src
  })
}

function encode(canvas, quality) {
  return new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality))
}
