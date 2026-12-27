/** 每次正式提交只生成一次。后端以练习和题号校验并发，重试沿用同一个编号。 */
export function submissionId() {
  return globalThis.crypto?.randomUUID?.() ?? Date.now().toString(36) + '-' + Math.random().toString(36).slice(2)
}
