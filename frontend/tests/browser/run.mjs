import { fileURLToPath } from 'node:url'
import { build } from 'vite'
import vue from '@vitejs/plugin-vue'
import { checkBrowser } from '../../../scripts/check-browser.mjs'

await checkBrowser(fileURLToPath(new URL('.', import.meta.url)), build, vue)
