/** 只累计前台校对所花的时间。没有事件明细、按键内容或定时器，连续静置最多计一分钟。 */
export function proofTime(now: () => number = () => performance.now()) {
  let total = 0
  let last: number | undefined
  function pause() {
    if (last == null) return
    total += Math.min(60_000, Math.max(0, now() - last))
    last = undefined
  }
  function active() {
    pause()
    if (typeof document === 'undefined' || !document.hidden) last = now()
  }
  function reset(seconds = 0) {
    total = Math.max(0, seconds) * 1000
    last = undefined
  }
  function seconds() {
    if (last != null) active()
    return Math.min(604800, Math.floor(total / 1000))
  }
  return { active, pause, reset, seconds }
}
