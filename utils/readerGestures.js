/**
 * How the epub reader tells taps, sideways swipes and vertical swipes apart.
 * Used for the page drag (epubjs) as well as for taps and the menu (Reader.vue),
 * so that one touch never counts as two gestures.
 */

/** A finger that stays within this distance (px) is a tap. */
export const TAP_SLOP = 16
/** Shortest slow drag (px) that turns the page or opens/closes the menu. */
export const SWIPE_DISTANCE = 60
// a flick may be shorter
const FLICK_DISTANCE = 32
const FLICK_VELOCITY = 0.3 // px per ms
// how much more sideways than vertical a swipe must be to turn the page
const SIDEWAYS_RATIO = 1.2

// touches that start in the bottom quarter only open the menu, they never turn a page
const MENU_ZONE_BOTTOM = 0.75

/** Where a touch is on the app's screen, also for touches inside the epub's iframe. */
export function viewportPoint(touch) {
  const frame = touch.target?.ownerDocument?.defaultView?.frameElement
  const offset = frame ? frame.getBoundingClientRect() : { left: 0, top: 0 }
  return { x: touch.clientX + offset.left, y: touch.clientY + offset.top }
}

/** @param {{y: number}} point from viewportPoint */
export function isInBottomZone(point) {
  return point.y > window.innerHeight * MENU_ZONE_BOTTOM
}

/**
 * @param {number} dx
 * @param {number} dy
 * @returns {'x'|'y'|null} null while the movement is still a tap
 */
export function gestureAxis(dx, dy) {
  const x = Math.abs(dx)
  const y = Math.abs(dy)
  if (Math.max(x, y) < TAP_SLOP) return null
  return x > y * SIDEWAYS_RATIO ? 'x' : 'y'
}

/**
 * Which way a sideways drag turns the page.
 * @param {number} dx
 * @param {number} timeMs
 * @returns {-1|0|1} 1 is the next page
 */
export function swipeDirection(dx, timeMs) {
  const distance = Math.abs(dx)
  const isFlick = distance >= FLICK_DISTANCE && distance / Math.max(1, timeMs) >= FLICK_VELOCITY
  if (distance < SWIPE_DISTANCE && !isFlick) return 0
  return dx < 0 ? 1 : -1
}

const patched = new WeakSet()
let onPageSwipe = null
let canSwipePage = null

/**
 * Replaces the touch handling of epubjs' Snap. The original turns the page
 * after 10px of sideways movement, also during a vertical swipe or a sloppy
 * tap, and turns two pages when dragged past the middle of the screen.
 *
 * Patches the prototype, because epubjs can replace its Snap while a book is open.
 *
 * @param {Object} snapper
 * @param {Object} options
 * @param {Function} options.onSwipe called when a swipe turns the page, before it moves
 * @param {Function} options.canSwipe whether pages can be swiped now
 */
export function patchSnapper(snapper, { onSwipe, canSwipe }) {
  onPageSwipe = onSwipe
  canSwipePage = canSwipe
  if (!snapper?.supportsTouch) return
  const proto = Object.getPrototypeOf(snapper)
  if (patched.has(proto)) return
  patched.add(proto)

  // the listeners are bound to the original methods: bind them again
  const isListening = !!snapper._onTouchStart
  if (isListening) snapper.removeListeners()

  proto.onTouchStart = function (e) {
    const { screenX, screenY } = e.touches[0]
    // quick swipes: finish the page turn that is still sliding instead of losing it
    if (this.snapping && this.snapTarget !== undefined) this.scroller.scrollLeft = this.snapTarget
    this.touchCanceler = true
    // still set after a resize, it would stop the first page turn halfway
    this.resizeCanceler = false
    // 'y' keeps the page still for the rest of this touch
    const canDrag = e.touches.length === 1 && canSwipePage() && !isInBottomZone(viewportPoint(e.touches[0]))
    this.dragAxis = canDrag ? null : 'y'
    this.dragScrolled = 0
    this.startTouchX = this.endTouchX = screenX
    this.startTouchY = this.endTouchY = screenY
    this.startTime = this.now()
  }

  proto.onTouchMove = function (e) {
    if (this.startTouchX === undefined) return
    const { screenX, screenY } = e.touches[0]
    this.touchCanceler = true
    if (!this.dragAxis) this.dragAxis = gestureAxis(screenX - this.startTouchX, screenY - this.startTouchY)
    if (this.dragAxis === 'x') {
      const before = this.element.scrollLeft
      this.element.scrollLeft = before - (screenX - this.endTouchX)
      this.dragScrolled += this.element.scrollLeft - before
      this.endTouchX = screenX
    }
    this.endTouchY = screenY
  }

  proto.onTouchEnd = function () {
    this.touchCanceler = false
    if (this.startTouchX === undefined) return
    const direction = this.dragAxis === 'x' ? swipeDirection(this.endTouchX - this.startTouchX, this.now() - this.startTime) : 0
    const left = this.scroller.scrollLeft
    const pageWidth = this.layout.pageWidth * this.layout.divisor
    const startPage = Math.round((left - this.dragScrolled) / pageWidth)
    const target = (startPage + direction) * pageWidth

    const lastLeft = this.scroller.scrollWidth - this.scroller.clientWidth
    if (direction && target >= 0 && target <= lastLeft + 1) onPageSwipe?.()

    this.dragAxis = null
    this.dragScrolled = 0
    this.startTouchX = this.startTouchY = this.startTime = this.endTouchX = this.endTouchY = undefined

    if (Math.round(left) !== Math.round(target)) {
      this.scrollLeft = left
      this.snapTarget = target
      this.smoothScrollTo(target)
    }
  }

  // scrollLeft can be a decimal
  proto.needsSnap = function () {
    return Math.round(this.scrollLeft) % (this.layout.pageWidth * this.layout.divisor) !== 0
  }

  if (isListening) snapper.addListeners()
}
