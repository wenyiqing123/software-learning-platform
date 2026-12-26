export interface MockExamOption {
  key: string
  text: string
}

export interface MockExamQuestion {
  id: number
  courseId?: number
  knowledgePointId?: number
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | 'JUDGE' | string
  stem: string
  options: MockExamOption[]
  knowledgePoint?: string
  difficulty?: number
}

export interface MockExamOutcome {
  questionId: number
  selected: string[]
  correct: boolean
  correctAnswer: string[]
  explanation?: string
}

export interface MockExamKpStat {
  name: string
  total: number
  correct: number
  accuracy: number
}

export interface MockExamMissedItem {
  question: MockExamQuestion
  outcome?: MockExamOutcome
}

export interface MockExamSummary {
  totalQuestions: number
  answeredCount: number
  unansweredCount: number
  correctCount: number
  score: number
  accuracy: number
  byKnowledgePoint: MockExamKpStat[]
  missedItems: MockExamMissedItem[]
}

export interface StoredMockExamSnapshot {
  courseId: number
  courseName: string
  durationMinutes: number
  questionCount: number
  questions: MockExamQuestion[]
  answersById: Record<number, string[]>
  flaggedIds: number[]
  currentIndex: number
  endTimeMs: number
}

const STORAGE_PREFIX = 'slp:mock-exam:v1:'

/**
 * 均匀确定性抽题：去重并保留题目 ID 升序，保证同一题库下抽题稳定可复现。
 */
export function pickExamQuestions<T extends { id: number }>(
  pool: ReadonlyArray<T>,
  targetCount: number,
): T[] {
  const unique: T[] = []
  const seen = new Set<number>()
  for (const item of pool) {
    if (!seen.has(item.id)) {
      seen.add(item.id)
      unique.push(item)
    }
  }
  if (targetCount <= 0 || unique.length <= targetCount) {
    return unique
  }
  const sorted = [...unique].sort((a, b) => a.id - b.id)
  if (targetCount === 1) return [sorted[0]!]
  const picked: T[] = []
  const usedIndices = new Set<number>()
  for (let i = 0; i < targetCount; i++) {
    const rawIdx = Math.round((i * (sorted.length - 1)) / (targetCount - 1))
    let idx = Math.min(Math.max(0, rawIdx), sorted.length - 1)
    while (usedIndices.has(idx) && idx < sorted.length - 1) idx++
    while (usedIndices.has(idx) && idx > 0) idx--
    if (!usedIndices.has(idx)) {
      usedIndices.add(idx)
      picked.push(sorted[idx]!)
    }
  }
  return picked
}

export function formatCountdown(remainingSeconds: number): string {
  const safe = Math.max(0, Math.floor(Number.isFinite(remainingSeconds) ? remainingSeconds : 0))
  const mm = String(Math.floor(safe / 60)).padStart(2, '0')
  const ss = String(safe % 60).padStart(2, '0')
  return `${mm}:${ss}`
}

/**
 * 汇总交卷后服务端判分结果；未作答题诚实计 0 分并纳入错题清单。
 */
export function summarizeMockExamResults(
  questions: ReadonlyArray<MockExamQuestion>,
  outcomesById: Readonly<Record<number, MockExamOutcome>>,
): MockExamSummary {
  const totalQuestions = questions.length
  let answeredCount = 0
  let correctCount = 0
  const kpMap = new Map<string, { total: number; correct: number }>()
  const missedItems: MockExamMissedItem[] = []

  for (const q of questions) {
    const kpName = (q.knowledgePoint || '').trim() || '未分类知识点'
    const bucket = kpMap.get(kpName) ?? { total: 0, correct: 0 }
    bucket.total++

    const outcome = outcomesById[q.id]
    if (outcome) {
      answeredCount++
      if (outcome.correct) {
        correctCount++
        bucket.correct++
      } else {
        missedItems.push({ question: q, outcome })
      }
    } else {
      missedItems.push({ question: q })
    }
    kpMap.set(kpName, bucket)
  }

  const score = totalQuestions > 0 ? Math.round((correctCount / totalQuestions) * 100) : 0
  const byKnowledgePoint: MockExamKpStat[] = Array.from(kpMap.entries()).map(([name, stat]) => ({
    name,
    total: stat.total,
    correct: stat.correct,
    accuracy: stat.total > 0 ? Math.round((stat.correct / stat.total) * 100) : 0,
  }))

  return {
    totalQuestions,
    answeredCount,
    unansweredCount: Math.max(0, totalQuestions - answeredCount),
    correctCount,
    score,
    accuracy: score,
    byKnowledgePoint,
    missedItems,
  }
}

function getStorageKey(): string | null {
  try {
    const uid = typeof localStorage !== 'undefined' ? localStorage.getItem('slp-user-id') : null
    if (!uid) return null
    return `${STORAGE_PREFIX}${uid}`
  } catch {
    return null
  }
}

export function saveMockExamSnapshot(snapshot: StoredMockExamSnapshot) {
  const key = getStorageKey()
  if (!key || typeof sessionStorage === 'undefined') return
  try {
    sessionStorage.setItem(key, JSON.stringify(snapshot))
  } catch {
    // 忽略受限存储异常
  }
}

export function readMockExamSnapshot(): StoredMockExamSnapshot | null {
  const key = getStorageKey()
  if (!key || typeof sessionStorage === 'undefined') return null
  try {
    const raw = sessionStorage.getItem(key)
    if (!raw) return null
    const parsed = JSON.parse(raw) as StoredMockExamSnapshot
    if (!parsed || !Array.isArray(parsed.questions) || !parsed.questions.length || !parsed.endTimeMs) {
      return null
    }
    return parsed
  } catch {
    return null
  }
}

export function clearMockExamSnapshot() {
  const key = getStorageKey()
  if (typeof sessionStorage === 'undefined') return
  try {
    if (key) sessionStorage.removeItem(key)
  } catch {
    // 忽略受限存储异常
  }
}
