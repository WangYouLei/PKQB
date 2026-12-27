/** 与后端 DocumentPolicy 支持的原件类型一致。 */
const types = ['pdf', 'doc', 'docx', 'txt', 'md', 'ppt', 'pptx', 'xls', 'xlsx']
export const acceptedDocuments = types.map(type => '.' + type).join(',')
export const maxDocumentBytes = 50 * 1024 * 1024

/** 对选择框和拖放执行同一套校验。服务端独立验证文件名、容量和实际文档内容。 */
export function documentError(file: Pick<File, 'name' | 'size'>): string {
  if (!file.size) return '文件为空，请重新选择'
  if (file.size > maxDocumentBytes) return '文件超过 50 MB 上限，请拆分后上传'
  const dot = file.name.lastIndexOf('.')
  if (file.name.length > 255 || dot < 1 || !types.includes(file.name.slice(dot + 1).toLowerCase())) {
    return '文件名过长或格式不支持，请重新选择'
  }
  return ''
}
