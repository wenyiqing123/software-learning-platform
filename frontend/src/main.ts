import '@fontsource-variable/dm-sans'
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import './styles.css'
import './styles-graph.css'
import './styles-learning.css'
import './styles-design-system.css'
import router from './router'
import { initTheme } from './composables/useTheme'
import { vReveal } from './directives/vReveal'
import { vSquashTrack } from './directives/vSquashTrack'
import { vFloatingDock } from './directives/vFloatingDock'

initTheme()

createApp(App).directive('reveal', vReveal).directive('squash-track', vSquashTrack).directive('floating-dock', vFloatingDock).use(createPinia()).use(router).mount('#app')
