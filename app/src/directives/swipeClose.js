// v-swipe-close="close"：底部弹层下拉关闭（原生 bottom sheet 手感）
// - 跟手：手指下移多少，弹层位移多少
// - 阈值：超过 80px 关闭，否则回弹
// - 内部可滚动时（scrollTop > 0）不抢手势，保证正常滚动
const CLOSE_THRESHOLD = 80

export const swipeClose = {
  mounted(el, binding) {
    const state = { startY: 0, dy: 0, dragging: false }

    const onDown = (e) => {
      if (e.pointerType === 'mouse') return
      state.dragging = el.scrollTop <= 0
      state.startY = e.clientY
      state.dy = 0
      if (!state.dragging) return
      el.style.transition = 'none'
    }

    const onMove = (e) => {
      if (!state.dragging) return
      const dy = e.clientY - state.startY
      if (dy <= 0) {
        state.dy = 0
        el.style.transform = ''
        return
      }
      state.dy = dy
      el.style.transform = `translateY(${dy}px)`
    }

    const onUp = () => {
      if (!state.dragging) return
      state.dragging = false
      el.style.transition = 'transform .22s cubic-bezier(.22,.61,.36,1)'
      if (state.dy > CLOSE_THRESHOLD) {
        el.style.transform = 'translateY(100%)'
        setTimeout(() => {
          el.style.transition = ''
          el.style.transform = ''
          binding.value?.()
        }, 160)
      } else {
        el.style.transform = ''
      }
      state.dy = 0
    }

    el.__swipeClose = { onDown, onMove, onUp }
    el.addEventListener('pointerdown', onDown, { passive: true })
    el.addEventListener('pointermove', onMove, { passive: true })
    el.addEventListener('pointerup', onUp, { passive: true })
    el.addEventListener('pointercancel', onUp, { passive: true })
  },
  unmounted(el) {
    const h = el.__swipeClose
    if (!h) return
    el.removeEventListener('pointerdown', h.onDown)
    el.removeEventListener('pointermove', h.onMove)
    el.removeEventListener('pointerup', h.onUp)
    el.removeEventListener('pointercancel', h.onUp)
  },
}
