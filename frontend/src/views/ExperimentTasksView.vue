<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { apiError, type ExperimentAssignment } from '../api/client'
import { studentTaskApi } from '../api/domainServices'
import { useRouter } from 'vue-router'
import AsyncContentBoundary from '../components/AsyncContentBoundary.vue'
import SectionHeading from '../components/SectionHeading.vue'
import { vReveal } from '../directives/vReveal'

const router = useRouter()
const assignments = ref<ExperimentAssignment[]>([])
const loading = ref(true)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    assignments.value = await studentTaskApi.listStudentExperimentTasks()
  } catch (cause) {
    error.value = apiError(cause, '实验任务暂时无法加载。')
  } finally {
    loading.value = false
  }
}

function startAssessment(task: ExperimentAssignment) {
  if (!task.taskOrder || task.status === 'COMPLETED' || task.taskStatus !== 'OPEN') return
  void router.push({
    path: '/evaluation',
    query: {
      taskKey: task.title,
      conditionKey: task.conditionKey,
      taskOrder: task.taskOrder,
      assignmentId: String(task.id),
      taskId: String(task.taskId)
    }
  })
}

function openQuestionnaire(task: ExperimentAssignment) {
  void router.push({
    path: '/evaluation',
    query: {
      taskKey: task.title,
      conditionKey: task.conditionKey,
      taskOrder: task.taskOrder || undefined,
      assignmentId: String(task.id),
      taskId: String(task.taskId)
    }
  })
}

onMounted(load)
</script>

<template>
  <div class="page-stack experiment-tasks-page">
    <SectionHeading v-reveal title="实验任务" description="阅读知情说明后按服务端分组顺序完成前测与实验任务" />
    <AsyncContentBoundary
      :loading="loading"
      :has-data="assignments.length > 0"
      :error="error"
      :empty="!loading && !error && assignments.length === 0"
      skeleton="cards"
      :skeleton-rows="2"
      min-height="240px"
      loading-title="正在加载实验任务"
      empty-title="暂无已分配实验任务"
      empty-text="当前账户还没有被分配实验任务。"
      @retry="load"
    >
      <section class="task-list">
        <article v-for="task in assignments" :key="task.id" class="task-card">
          <div class="task-card-heading">
            <div>
              <strong>{{ task.title }}</strong>
              <small>{{ task.groupName }} · {{ task.conditionKey }} · {{ task.experimentType }}</small>
            </div>
            <span :class="['status-tag', task.status.toLowerCase()]">
              {{ task.status === 'ASSIGNED' ? '待开始' : task.status === 'IN_PROGRESS' ? '进行中' : '已完成' }}
            </span>
          </div>
          <p>{{ task.description || '完成指定问答实验并提交真实服务器结果。' }}</p>
          <div class="task-protocol">
            <span class="protocol-order">{{ task.taskOrder ? `顺序 ${task.taskOrder}` : '顺序未记录' }}</span>
            <span>前测 → 任务 → 后测</span>
            <span>可补录延后测验</span>
          </div>
          <div class="task-question">{{ task.question }}</div>
          <div class="task-actions">
            <button
              type="button"
              class="button button-dark"
              :aria-label="'开始实验任务 ' + task.id"
              :disabled="task.status === 'COMPLETED' || task.taskStatus !== 'OPEN' || !task.taskOrder"
              @click="startAssessment(task)"
            >
              {{ task.status === 'COMPLETED' ? '已完成' : task.taskStatus !== 'OPEN' ? '等待开放' : !task.taskOrder ? '顺序未记录（已禁用）' : '开始评估与任务' }}
            </button>
            <button
              type="button"
              class="button button-outline"
              :disabled="task.status === 'COMPLETED'"
              @click="openQuestionnaire(task)"
            >
              仅查看评估说明
            </button>
          </div>
        </article>
      </section>
    </AsyncContentBoundary>
  </div>
</template>

<style scoped>
.experiment-tasks-page {
  font-variant-numeric: tabular-nums;
}

.task-list {
  display: grid;
  gap: 16px;
}

.task-card {
  display: grid;
  gap: 16px;
  min-width: 0;
  padding: var(--card-padding);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  overflow-wrap: anywhere;
}

.task-card-heading {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 12px;
}

.task-card-heading > div {
  min-width: 0;
}

.task-card-heading strong,
.task-card-heading small {
  display: block;
}

.task-card-heading small {
  margin-top: 5px;
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.task-card p {
  margin: 0;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.task-protocol {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.task-protocol span {
  padding: 4px 8px;
  color: var(--accent);
  background: var(--accent-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
}

.protocol-order {
  font-weight: 600;
}

.task-question {
  padding: 12px 16px;
  color: var(--text);
  background: var(--surface-soft);
  border-left: 3px solid var(--accent);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  font-size: var(--fs-small);
  overflow-wrap: anywhere;
}

.status-tag {
  padding: 4px 8px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  align-self: flex-start;
}

.status-tag.assigned {
  background: var(--warning-soft);
  color: var(--warning);
}

.status-tag.in_progress {
  background: var(--info-soft);
  color: var(--info);
}

.status-tag.completed {
  background: var(--accent-soft);
  color: var(--accent);
}

.task-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 4px;
}
</style>
