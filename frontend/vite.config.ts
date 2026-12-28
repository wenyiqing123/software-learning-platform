import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  optimizeDeps: {
    // 预打包路由懒加载引用的 ECharts 子路径，防止冷启动首次跳入首页时触发全量依赖重优化与重载
    include: [
      'echarts/core',
      'echarts/charts',
      'echarts/components',
      'echarts/renderers',
    ],
  },
  build: {
    // Graph renderers are route-level vendor chunks; keep the warning threshold
    // aligned with the largest renderer after the actual split, not the app shell.
    chunkSizeWarningLimit: 1500,
    rolldownOptions: {
      output: {
        manualChunks(id) {
          const normalized = id.replaceAll('\\', '/')
          if (!normalized.includes('/node_modules/')) return undefined
          if (normalized.includes('/three/')) return 'graph-three'
          if (normalized.includes('/@antv/layout/') || normalized.includes('/@antv/hierarchy/')) return 'graph-layout'
          if (normalized.includes('/@antv/g-canvas/') || normalized.includes('/@antv/g/')) return 'graph-renderer'
          if (normalized.includes('/@antv/component/')) return 'graph-ui'
          if (normalized.includes('/@antv/algorithm/') || normalized.includes('/@antv/graphlib/')) return 'graph-algorithm'
          if (normalized.includes('/@antv/g6/')) return 'graph-g6'
          if (normalized.includes('/echarts/')) return 'charts'
          if (normalized.includes('/mermaid/dist/chunks/')) return undefined
          if (normalized.includes('/mermaid/') || normalized.includes('/@mermaid-js/')) return 'mermaid-core'
          if (normalized.includes('/elkjs/')) return 'mermaid-elk'
          if (normalized.includes('/cytoscape') || normalized.includes('/dagre') || normalized.includes('/d3/') || normalized.includes('/d3-') || normalized.includes('/khroma/')) return 'mermaid-layout'
          if (normalized.includes('/katex/')) return 'mermaid-math'
          if (normalized.includes('/element-plus/') || normalized.includes('/@element-plus/')) return 'element-plus'
          if (normalized.includes('/vue/') || normalized.includes('/vue-router/') || normalized.includes('/pinia/')) return 'vue-core'
          if (normalized.includes('/axios/') || normalized.includes('/@lucide/vue/')) return 'ui-vendor'
          return 'vendor'
        },
      },
    },
  },
  server: {
    watch: {
      awaitWriteFinish: {
        stabilityThreshold: 120,
        pollInterval: 40,
      },
    },
    proxy: {
      '/api': 'http://127.0.0.1:8080',
    },
  },
  test: {
    environment: 'jsdom',
  },
})
