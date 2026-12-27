/**
 * 获取模型渠道的显示名称
 */
export function getChannelDisplayName(channel: string | undefined): string {
  if (!channel) return '阿里云百炼'
  const channelMap: Record<string, string> = {
    'dashscope': '阿里云百炼',
    'openai': 'OpenAI 兼容',
    'deepseek': 'DeepSeek',
    'zhipu': '智谱 GLM',
    'kimi': 'Kimi',
    'wenxin': '百度文心',
    'hunyuan': '腾讯混元'
  }
  return channelMap[channel] || channel
}

/**
 * 获取渠道对应的输入提示
 */
export function getPlaceholderForChannel(channel: string): string {
  const placeholderMap: Record<string, string> = {
    'dashscope': '请输入模型名称，如 qwen-plus、deepseek-v4',
    'openai': '请输入模型名称，如 gpt-4o、claude-3',
    'deepseek': '请输入模型名称，如 deepseek-chat、deepseek-reasoner',
    'zhipu': '请输入模型名称，如 glm-4-plus',
    'kimi': '请输入模型名称，如 moonshot-v1-128k',
    'wenxin': '请输入模型名称，如 ernie-4.0-8k-latest',
    'hunyuan': '请输入模型名称，如 hunyuan-pro'
  }
  return placeholderMap[channel] || '请输入模型名称'
}
