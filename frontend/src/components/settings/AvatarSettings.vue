<template>
  <div class="settings-card">
    <div class="card-header">
      <div class="header-icon">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/>
          <circle cx="12" cy="7" r="4"/>
        </svg>
      </div>
      <div class="header-content">
        <h2>个人头像</h2>
        <p>上传您的个人头像</p>
      </div>
    </div>

    <div class="card-body">
      <div class="avatar-section">
        <div class="avatar-preview">
          <img
            v-if="userStore.avatarUrl"
            :src="userStore.avatarUrl"
            alt="用户头像"
            class="avatar-image"
          />
          <div v-else class="avatar-placeholder">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/>
              <circle cx="12" cy="7" r="4"/>
            </svg>
          </div>
        </div>
        <div class="avatar-actions">
          <input
            type="file"
            ref="fileInput"
            accept="image/jpeg,image/png,image/webp,image/gif,image/bmp"
            @change="handleFileSelect"
            style="display: none"
          />
          <button class="btn btn-primary" @click="triggerFileSelect" :disabled="uploading">
            <svg v-if="uploading" class="spinner" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" fill="none" stroke-dasharray="31.4 31.4" stroke-linecap="round"/>
            </svg>
            {{ uploading ? '上传中...' : '上传头像' }}
          </button>
          <p class="avatar-hint">支持 JPG、PNG、WebP、GIF、BMP 格式，上限 5 MiB，建议尺寸 200×200 像素</p>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useUserStore } from '@/stores/user'
import { apiGetAvatarUploadPath, apiUpdateAvatar } from '@/api'

const userStore = useUserStore()
const uploading = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

function triggerFileSelect() {
  fileInput.value?.click()
}

async function handleFileSelect(event: Event) {
  const target = event.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return

  if (!['image/jpeg', 'image/png', 'image/webp', 'image/gif', 'image/bmp'].includes(file.type)) {
    alert('请选择 JPG 或 PNG 格式的头像')
    return
  }

  if (file.size > 5 * 1024 * 1024) {
    alert('图片大小不能超过 5MB')
    return
  }

  uploading.value = true
  try {
    // contentType 必传且与下方 PUT 请求头一致，否则 OSS 预签名校验会失败
    const uploadPathRes = await apiGetAvatarUploadPath(file.type)
    if (uploadPathRes.code !== 200 || !uploadPathRes.data.uploadUrl) {
      alert('获取上传路径失败')
      return
    }

    const { objectKey, uploadUrl } = uploadPathRes.data

    const uploadResponse = await fetch(uploadUrl, {
      method: 'PUT',
      body: file,
      headers: {
        'Content-Type': file.type
      }
    })

    if (!uploadResponse.ok) {
      alert('上传失败')
      return
    }

    const updateRes = await apiUpdateAvatar(objectKey)
    if (updateRes.code === 200 && updateRes.data) {
      userStore.updateAvatar(updateRes.data)
      alert('头像上传成功！')
    } else {
      alert(updateRes.message || '更新头像失败')
    }
  } catch (error: unknown) {
    alert((error as Error).message || '上传失败')
  } finally {
    uploading.value = false
    if (fileInput.value) {
      fileInput.value.value = ''
    }
  }
}
</script>

<style scoped>
.avatar-section {
  display: flex;
  align-items: center;
  gap: 24px;
}

.avatar-preview {
  width: 100px;
  height: 100px;
  border-radius: 50%;
  overflow: hidden;
  border: 3px solid var(--border-glass);
  background: var(--bg-glass);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.avatar-image {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.avatar-placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(99, 102, 241, 0.1);
}

.avatar-placeholder svg {
  width: 48px;
  height: 48px;
  color: var(--accent);
}

.avatar-actions {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.avatar-hint {
  font-size: 12px;
  color: var(--text-muted);
}

@media (max-width: 640px) {
  .avatar-section {
    flex-direction: column;
    align-items: center;
    text-align: center;
  }
}
</style>
