/** 读取历史卷中以 JSON 字符串保存的选项和步骤。保留空位及原始次序。 */
export function questionStrings(json?: string | null): string[] {
  if (!json) return []
  try {
    const value = JSON.parse(json)
    return Array.isArray(value) ? value.map(item => String(item ?? '')) : []
  } catch { return [] }
}
