export interface TripleQualifier {
  kind: 'condition' | 'scope' | 'negation' | 'time' | string
  text: string
}
export interface TripleProvenance {
  sourceDocument?: string | null
  section?: string | null
  slideNumbers?: number[]
  evidenceQuote?: string | null
  qualifiers?: TripleQualifier[]
  subjectId?: string | null
  subjectName?: string | null
}
export interface GraphNode { id: string; label: string; category?: string }
export interface GraphEdge { source: string; target: string; label: string; score?: number }
export interface GraphResponse { nodes: GraphNode[]; edges: GraphEdge[]; evidence: unknown[]; available: boolean }
export interface WeakEdgeQuestionOption { key: string; text: string }
export interface WeakEdgeQuestionView {
  id: number
  courseId?: number | null
  knowledgePointId?: number | null
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | string
  stem: string
  options: WeakEdgeQuestionOption[]
  knowledgePoint?: string
  difficulty?: number
}
export interface WeakKnowledgeEdgeItem {
  id: string
  courseId?: number | null
  knowledgePointId: number
  knowledgePointName: string
  subject: string
  predicate: string
  object: string
  score: number
  sourceKind: 'WRONG_QUESTION' | 'LOW_RETENTION' | string
  remediationMode: 'WRONG_REMEDIATION' | 'MASTERY_BOOST' | string
  effectiveMastery: number
  reasonHint: string
  clozeKind: 'PREDICATE' | string
  clozeOptions: string[]
  sourceQuestionId: number
  verificationQuestion: WeakEdgeQuestionView
}
export interface WeakKnowledgeEdgesResponse {
  focusEntity: string
  weakPointCount: number
  items: WeakKnowledgeEdgeItem[]
}
export type ReviewUrgency = 'FRESH' | 'FADING' | 'DUE'
export interface KnowledgePoint { id: number; courseId: number; chapterId: number; name: string; graphEntity: string; description?: string; sortOrder: number; mastery: number; peakMastery?: number; effectiveMastery?: number; daysSinceLastPractice?: number; reviewUrgency?: ReviewUrgency }
export interface PrerequisitePathNode { id: number; courseId: number; chapterId: number; name: string; graphEntity: string; mastery: number; prerequisiteIds: number[]; status: 'MASTERED' | 'IN_PROGRESS' | 'UP_NEXT' | 'BLOCKED'; peakMastery?: number; effectiveMastery?: number; daysSinceLastPractice?: number; reviewUrgency?: ReviewUrgency }
export interface PrerequisitePath { targetId: number; courseId: number; nodes: PrerequisitePathNode[]; cycleDetected: boolean }
export interface PrerequisiteQualityIssue { code: string; severity: 'ERROR' | 'WARNING'; pointId: number | null; pointName: string | null; relatedPointId: number | null; relatedPointName: string | null; message: string }
export interface PrerequisiteQualityReport { courseId: number; pointCount: number; validEdgeCount: number; errorCount: number; warningCount: number; valid: boolean; issues: PrerequisiteQualityIssue[] }
export interface MasteryMapNode { id: number; courseId: number; chapterId?: number; name: string; graphEntity: string; mastery: number; attemptCount: number; correctCount: number; dueReviewCount: number; status: 'MASTERED' | 'IN_PROGRESS' | 'BLOCKED' | 'UP_NEXT'; prerequisiteIds: number[]; peakMastery?: number; effectiveMastery?: number; daysSinceLastPractice?: number; reviewUrgency?: ReviewUrgency; feynmanScore?: number | null }
export interface MasteryMapEdge { source: number; target: number; relation: string }
export interface MasteryMap { courseId: number | null; courseName: string; nodes: MasteryMapNode[]; edges: MasteryMapEdge[] }
export interface LearningReportDiagnosisClosure { completedCycles: number; resolvedWeakPoints: number; averageGain: number }
export interface LearningReportErrorTypeStat { errorType: string; count: number }
export interface LearningReportWrongRemediation {
  unmasteredCount: number
  masteredTotal: number
  verifiedCount: number
  periodRemediatedCount: number
  remediationRate: number
  errorTypeDistribution: LearningReportErrorTypeStat[]
}
export interface SrlStageCountItem {
  stageCode: 'PLANNING' | 'READING' | 'AI_SCAFFOLD' | 'MONITORING' | 'EVALUATION' | 'ELABORATION' | string
  stageLabel: string
  shortCode: 'MC.P' | 'LC.FR' | 'AI.S' | 'MC.M' | 'MC.E' | 'HC.EO' | string
  count: number
  sharePercent: number
}
export interface SrlTransitionItem {
  fromCode: string
  fromLabel: string
  toCode: string
  toLabel: string
  count: number
  probability: number
  isOffloadingLoop: boolean
}
export interface SrlProcessModelView {
  totalActions: number
  episodeCount: number
  patternCode: 'STRATEGIC_SELF_REGULATION' | 'METACOGNITIVE_LAZINESS_RISK' | 'TRIAL_AND_ERROR_DRILLING' | 'INSUFFICIENT_TRACE' | string
  patternLabel: string
  aiOffloadingLoopRatio: number
  deepRegulationRatio: number
  diagnosisSummary: string
  recommendedActionLabel: string
  recommendedRoute: string
  stageCounts: SrlStageCountItem[]
  topTransitions: SrlTransitionItem[]
}
export interface LearningReport { from: string; to: string; days: number; courseId?: number; courseName: string; reading: { totalSections: number; completedSections: number; completedInPeriod: number }; practice: { attempts: number; correct: number; accuracy: number }; reviews: { reviews: number; correct: number; accuracy: number }; plans: { totalTasks: number; completedTasks: number; plannedMinutes: number; completedMinutes: number }; dailyActivity: { date: string; attempts: number; correct: number; readingCompleted: number }[]; chapters: { chapterId: number; chapterName: string; totalSections: number; completedSections: number; completedInPeriod: number }[]; knowledge: { pointId: number; pointName: string; mastery: number; attempts: number; correct: number; dueReviewCount: number }[]; diagnosisClosure?: LearningReportDiagnosisClosure | null; wrongRemediation?: LearningReportWrongRemediation | null; srlProcess?: SrlProcessModelView | null }
export interface LearningNote { id: number; sectionId?: number; knowledgePointId?: number; title: string; content: string; tags: string[]; createdAt?: string; updatedAt?: string }
export interface NoteCoverageTriplePoint { subject: string; predicate: string; object: string; label: string }
export interface NoteCoverageAuditResult {
  noteId: number
  knowledgePointId?: number | null
  conceptName: string
  graphAvailable: boolean
  coveragePercent: number
  coveredCount: number
  totalCount: number
  coveredPoints: NoteCoverageTriplePoint[]
  missingPoints: NoteCoverageTriplePoint[]
  summary: string
}
export interface TransferPrior {
  sourceKnowledgePointId: number
  sourceKnowledgePointName: string
  sourceCourseId: number
  sourceEffectiveMastery: number
  estimatedPriorPercent: number
  sharedTerms: string[]
  notice: string
}
export interface LearningBookmark { targetType: 'SECTION' | 'KNOWLEDGE_POINT'; targetId: number; bookmarked: boolean }
export interface RecommendationItem {
  id: number
  knowledgePointId?: number
  title: string
  reason: string
  kind: string
  score: number
  knowledgePoint?: string
  peakMastery?: number | null
  effectiveMastery?: number | null
  daysSinceLastPractice?: number | null
  reviewUrgency?: ReviewUrgency | string | null
  autonomyLevel?: 'RED' | 'YELLOW' | 'GREEN' | string | null
  autonomyLabel?: string | null
  srlQuadrant?: string | null
  primaryActionType?: string | null
  primaryActionLabel?: string | null
  primaryRoute?: string | null
  courseId?: number | null
  sectionId?: number | null
  transferPrior?: TransferPrior | null
}
export interface LearningBookmarkItem {
  targetType: 'SECTION' | 'KNOWLEDGE_POINT'
  targetId: number
  title: string
  courseId?: number
  courseName?: string
  knowledgePointId?: number
  knowledgePointName?: string
  graphEntity?: string
  createdAt?: string
}
export interface TeachingDiagnosisProfileCount {
  profileType: string
  profileLabel: string
  learnerCount: number
}
export interface TeachingDiagnosisSummary {
  completedCycles: number
  averageGain: number
  totalResolvedWeakPoints: number
  profiles: TeachingDiagnosisProfileCount[]
}
export interface TeachingCommonMistake {
  questionId: number
  questionStem: string
  courseId?: number
  knowledgePointId?: number
  knowledgePointName: string
  wrongLearners: number
  totalWrongCount: number
  topWrongOption: string
  commonErrorType: string
  commonRootCause: string
  stuckTriple: string
}
export interface CohortSrlProcessSummary {
  analyzedLearners: number
  strategicCount: number
  offloadingRiskCount: number
  trialErrorCount: number
  accumulatingCount: number
  meanDeepRegulationRatio: number
  meanAiOffloadingRatio: number
}
export interface TeachingDashboard { from: string; to: string; days: number; courseId?: number; courseName: string; overview: { activeLearners: number; totalSections: number; completedReads: number; attempts: number; correct: number; openWrong: number; averageMastery: number }; dailyActivity: { date: string; activeLearners: number; attempts: number; correct: number; completedReads: number }[]; weakPoints: { pointId: number; pointName: string; averageMastery: number; attempts: number; learners: number }[]; diagnosisSummary?: TeachingDiagnosisSummary | null; commonMistakes?: TeachingCommonMistake[]; srlSummary?: CohortSrlProcessSummary | null }

export type RemediationStatus = 'PENDING' | 'ANALYZED' | 'VERIFYING' | 'VERIFIED' | 'MANUAL_MASTERED'

export interface WrongQuestionView {
  id: number
  questionId: number
  question: string
  knowledgePoint: string
  wrongCount: number
  status: string
  knowledgePointId?: number | null
  hasAnalysis?: boolean
  remediationStatus?: RemediationStatus
  verifiedCount?: number
  targetVerifyCount?: number
}

export interface WrongQuestionTripleInsight {
  subject: string
  predicate: string
  object: string
  interpretation: string
}

export interface WrongQuestionFaithfulnessSummary {
  verdict: string
  supportRate: number
  contradictedClaims: number
  checkedTriples: number
  guardTriggered: boolean
}

export interface WrongQuestionAnalysis {
  id?: number
  questionId: number
  lastWrongOption: string
  errorType: string
  rootCause: string
  conceptContrast: string
  relatedTriples: WrongQuestionTripleInsight[]
  remediationSteps: string[]
  source: 'LLM' | 'RULE_FALLBACK' | 'RULE_FAITHFULNESS_GUARD' | string
  faithfulnessAudit?: WrongQuestionFaithfulnessSummary | null
  cached: boolean
  updatedAt?: string
}

export interface WrongQuestionRemediationContext {
  questionId: number
  knowledgePointId?: number | null
  knowledgePointName?: string | null
  wrongCount: number
  remediationStatus: RemediationStatus
  verifiedCount: number
  targetVerifyCount: number
  analysis?: WrongQuestionAnalysis | null
  logs: { id: number; attemptQuestionId: number; verificationMode: string; correct: boolean; createdAt: string }[]
}

export interface SimilarQuestionItem {
  id: number
  type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | string
  stem: string
  options: { key: string; text: string }[]
  knowledgePoint: string
  difficulty?: number
  matchType: 'SAME_KP' | 'TRIPLE_NEIGHBOR' | 'PREREQUISITE' | 'SIMILAR_MISCONCEPTION' | string
  matchReason: string
  tripleEvidence?: string
}

export interface WrongQuestionVerifyResult {
  attemptId: number
  sourceQuestionId: number
  attemptQuestionId: number
  correct: boolean
  correctAnswer: string[]
  explanation: string
  verificationMode: string
  verifiedCount: number
  targetVerifyCount: number
  autoMastered: boolean
  remediationStatus: RemediationStatus
  masteryDelta: number
  nextAction: string
}

export interface FlashcardSeedResult {
  knowledgePointId: number
  knowledgePointName: string
  alreadyExists: boolean
  message: string
}

export interface NoteSeedResult {
  noteId: number
  knowledgePointId: number
  alreadyExists: boolean
  message: string
}
export interface Course { id: number; code: string; name: string; term: string; description?: string; graphSpaceId?: number; enabled?: boolean }
export interface QuestionBankVersion { id: number; courseId: number; courseName: string; versionName: string; status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'; sourceFilename: string; createdBy?: number; createdAt?: string; publishedAt?: string; questionCount: number }
export interface QuestionBankImportError { rowNumber: number; message: string }
export interface QuestionBankImportResult { importId?: number; versionId: number; totalRows: number; successCount: number; errorCount: number; errors: QuestionBankImportError[] }
export interface QuestionBankPreviewQuestion { id: number; courseId: number; knowledgePointId: number; type: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE'; stem: string; options: { key: string; text: string }[]; answer: string[]; explanation: string; difficulty: number; enabled: boolean }
export interface MicroLessonTriple { subject: string; predicate: string; object: string; score: number }
export interface MicroLessonCommonError { stem: string; explanation: string; wrongCount: number }
export interface MicroLessonSelfTest { questionId: number; stem: string; options: { key: string; text: string }[] }
export interface MicroLessonPrerequisite { id: number; name: string; graphEntity: string }
export interface MicroLessonDraft { id: number; courseId: number; sectionId: number; title: string; status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'; summary?: string; generatedText: string; objectives: string[]; triples: MicroLessonTriple[]; commonErrors: MicroLessonCommonError[]; selfTests: MicroLessonSelfTest[]; prerequisites: MicroLessonPrerequisite[]; evidence?: { courseId?: number; sectionId?: number; knowledgePointId?: number; graphEntity: string; tripleCount: number; generatedAt?: string }; createdAt?: string; publishedAt?: string }
export type ExperimentTypeCode = 'METHODS' | 'QWEN_MATRIX' | 'KG_LITERATURE' | 'PEDAGOGICAL_STRATEGY'
export interface ExperimentTask { id: number; title: string; description: string; experimentType: ExperimentTypeCode; question: string; referenceAnswer: string; expectedEntities: string[]; includeAblations: boolean; status: 'DRAFT' | 'OPEN' | 'CLOSED'; createdBy?: number; groupCount: number; assignmentCount: number }
export interface ExperimentGroup { id: number; taskId: number; name: string; conditionKey: string; sortOrder: number; taskOrder?: 'A→B' | 'B→A' }
export interface ExperimentAssignment { id: number; taskId: number; groupId: number; userId?: number; status: 'ASSIGNED' | 'IN_PROGRESS' | 'COMPLETED'; title: string; description: string; experimentType: ExperimentTypeCode; question: string; referenceAnswer?: string; taskStatus: string; groupName: string; conditionKey: string; taskOrder?: 'A→B' | 'B→A'; startedAt?: string; completedAt?: string }
export interface AdminExperimentAssignment { id: number; taskId: number; groupId: number; userId: number; username: string; displayName: string; groupName: string; conditionKey: string; taskOrder?: 'A→B' | 'B→A'; status: 'ASSIGNED' | 'IN_PROGRESS' | 'COMPLETED'; assignedAt?: string; startedAt?: string; completedAt?: string; runCount: number }
export interface SpacedReviewCard { wrongQuestionId: number; questionId: number; question: string; knowledgePoint?: string; questionType: string; options: { key: string; text: string }[]; wrongCount: number; dueAt: string; previousIntervalMinutes: number; sectionId?: number }
export interface SpacedReviewResult { attemptId: number; questionId: number; correct: boolean; correctAnswer: string[]; explanation?: string; recallRating: number; intervalMinutes: number; nextDueAt: string; mastered: boolean; consecutiveSuccessfulReviews: number }
export interface StudyPlanTask { id: number; type: 'REVIEW' | 'READING' | 'PRACTICE'; targetId: number; title: string; detail: string; minutes: number; reason: string; state: 'PENDING' | 'COMPLETED' | 'SKIPPED'; path: string }
export interface StudyPlan { id: number; date: string; budgetMinutes: number; tasks: StudyPlanTask[]; scheduleMode?: 'BLOCKED' | 'INTERLEAVED' }
export interface StudyPlanForecastDay { date: string; reviewDueCount: number; flashcardDueCount: number; totalCount: number; estimatedMinutes: number; overloaded: boolean }
export interface StudyPlanForecast { days: number; totalDueCount: number; peakDate: string; peakEstimatedMinutes: number; items: StudyPlanForecastDay[] }
export interface QuestionCalibrationItem {
  questionId: number
  courseId: number
  stem: string
  knowledgePointName?: string | null
  currentDifficulty: number
  calibratedDifficulty: number
  sampleSize: number
  empiricalPassRate: number
  pointBiserial: number
  estimatedDiscrimination: number
  status: 'LOW_SAMPLE' | 'REVIEW_REQUIRED' | 'TOO_EASY' | 'TOO_HARD' | 'DRIFTED' | 'HEALTHY' | string
  statusLabel: string
}
export interface AdaptivePracticeItem {
  questionId: number
  stem: string
  knowledgePointId?: number
  knowledgePointName?: string
  difficulty?: number
  mastery: number
  wrongCount: number
  due: boolean
  score: number
  reason: string
  predictedCorrectRate?: number | null
  fisherInfo?: number | null
  selectionTag?: string | null
  blockedByPrerequisite?: boolean
}
export interface QuizDiagnosis { optionKey: string; optionText: string; knowledgePointId: number; knowledgePointName: string; rationale: string; sectionId?: number; sectionTitle?: string; practiceQuestionId?: number }
export interface ConfiguredQuizDiagnosis { id: number; optionKey: string; optionText: string; knowledgePointId: number; knowledgePointName: string; rationale: string; enabled: boolean }
export interface EvaluationSession { id: number; conditionKey: string; taskKey: string; taskOrder?: string; assignmentId?: number; consentVersion: string; startedAt: string; completedAt?: string; elapsedSeconds?: number; psychologicalEffort?: number; feedback?: string; completedPhases?: string[] }
export interface EvaluationSummary {
  conditionKey: string
  sampleCount: number
  meanPreScore?: number
  medianPreScore?: number
  stddevPreScore?: number
  iqrPreScore?: number
  meanPostScore?: number
  medianPostScore?: number
  stddevPostScore?: number
  iqrPostScore?: number
  meanDelayedScore?: number
  medianDelayedScore?: number
  stddevDelayedScore?: number
  iqrDelayedScore?: number
  meanGain?: number
  meanEffort?: number
  medianEffort?: number
  stddevEffort?: number
  iqrEffort?: number
  meanElapsedSeconds?: number
  medianElapsedSeconds?: number
  stddevElapsedSeconds?: number
  iqrElapsedSeconds?: number
  feedbackCount: number
  meanIcl?: number | null
  meanEcl?: number | null
  meanGcl?: number | null
  meanInstructionalEfficiency?: number | null
  medianInstructionalEfficiency?: number | null
  meanZPerformance?: number | null
  meanZEffort?: number | null
  meanGermaneLoadRatio?: number | null
  orderABCount?: number | null
  orderBACount?: number | null
  orderBalanceStatus?: 'BALANCED' | 'IMBALANCED' | 'UNASSIGNED' | string | null
}
export interface EvaluationOrderBalanceSummary {
  conditionAOrderAB: number
  conditionAOrderBA: number
  conditionABalanceStatus: 'BALANCED' | 'IMBALANCED' | 'UNASSIGNED' | string
  conditionBOrderAB: number
  conditionBOrderBA: number
  conditionBBalanceStatus: 'BALANCED' | 'IMBALANCED' | 'UNASSIGNED' | string
}
export interface EvaluationMetricComparison {
  metricKey: string
  metricLabel: string
  status: 'OK' | 'INSUFFICIENT_SAMPLE' | string
  nA: number
  nB: number
  meanA?: number | null
  meanB?: number | null
  medianA?: number | null
  medianB?: number | null
  medianDiff?: number | null
  mannWhitneyU?: number | null
  mannWhitneyZ?: number | null
  mannWhitneyPValue?: number | null
  cliffsDelta?: number | null
  cliffsMagnitude?: 'NEGLIGIBLE' | 'SMALL' | 'MEDIUM' | 'LARGE' | string | null
  hedgesG?: number | null
  pairedN: number
  pairedMedianDiff?: number | null
  wilcoxonW?: number | null
  wilcoxonPValue?: number | null
}
export interface EvaluationComparisonReport {
  conditionA: string
  conditionB: string
  sampleCountA: number
  sampleCountB: number
  pairedParticipants: number
  orderBalance: EvaluationOrderBalanceSummary
  metrics: EvaluationMetricComparison[]
  complianceNotice: string
}
export interface EvaluationCalibrationQuadrantItem {
  quadrantCode?: string
  code?: string
  quadrantLabel?: string
  label?: string
  count?: number
  sampleCount?: number
  sharePercent?: number
  ratio?: number
  percentage?: number
  description?: string
}
export interface EvaluationConditionCalibrationItem {
  conditionKey: string
  calibratedCount?: number
  sampleCount?: number
  meanIcl?: number | null
  meanEcl?: number | null
  meanGcl?: number | null
  meanGain?: number | null
  meanElapsedSeconds?: number | null
  optimalSynergyCount?: number
  extraneousFrictionCount?: number
  dominantQuadrantLabel?: string | null
}
export interface EvaluationLoadCalibrationReport {
  totalCompletedSessions: number
  calibratedThreeDimSessions: number
  spearmanEclVsGain?: number | null
  spearmanGclVsGain?: number | null
  spearmanElapsedVsEffort?: number | null
  extraneousFrictionAlertCount: number
  illusionOfCompetenceCount: number
  academicBoundaryNote: string
  quadrants: EvaluationCalibrationQuadrantItem[]
  byCondition?: EvaluationConditionCalibrationItem[]
}
export type FaithfulnessRiskLevel = 'VERIFIED' | 'CAUTION' | 'CONTRADICTION_ALERT'
export type ClaimVerdictStatus = 'SUPPORTED' | 'PARTIAL' | 'UNSUPPORTED' | 'CONTRADICTED'
export type ClaimIssueFlag =
  | 'DIRECTION_INVERSION'
  | 'NEGATION_CONFLICT'
  | 'QUALIFIER_OMITTED'
  | 'UNSUPPORTED_NUMBER'
  | 'CITATION_MISMATCH'
export interface ClaimVerdictView {
  claimIndex: number
  claimText: string
  status: ClaimVerdictStatus | string
  citedIndices: number[]
  matchedTripleIndex?: number | null
  issueFlags: (ClaimIssueFlag | string)[]
  reason: string
}
export interface FaithfulnessAuditView {
  riskLevel: FaithfulnessRiskLevel | string
  symbolicEntailment: number
  contradictionRate: number
  netFidelity: number
  tripleCoverage: number
  qualifierPreservation?: number | null
  totalClaims: number
  supportedClaims: number
  partialClaims: number
  unsupportedClaims: number
  contradictedClaims: number
  warningSummaries: string[]
  claimVerdicts: ClaimVerdictView[]
}
export interface FaithfulnessPatchView {
  status: 'READY' | 'RULE_FALLBACK' | string
  triggerReason: string
  summary: string
  suggestedRevision: string
  correctedClaims: string[]
  citedIndices: number[]
  generatedMs: number
  modelAssisted: boolean
}
export interface TutorHintEvidence { subject: string; predicate: string; object: string; score: number }
export type TutorIntentCode =
  | 'CONCEPT_QA'
  | 'DOC_AUTHORING'
  | 'LOCAL_FILE_INSPECT'
  | 'DIAGNOSIS_AND_PLAN'
  | 'STUDY_ACTION_HITL'
  | 'SOCRATIC_OR_FEYNMAN'

export interface TutorIntentRoute {
  intent: TutorIntentCode | string
  label: string
  source: 'EXPLICIT' | 'RULE' | 'LLM' | 'FALLBACK' | string
  confidence: number
  reason: string
  activeToolGroups: string[]
  prunedToolCount: number
  totalToolCount: number
  parallelFanout: boolean
  requiresPlan: boolean
  suggestFeynmanTab?: boolean
}

export interface TutorExecutionPlanStep {
  stepId: string
  order: number
  title: string
  targetGroup: string
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'SKIPPED' | 'FAILED' | string
  durationMs?: number | null
  summary?: string | null
}

export interface TutorExecutionPlan {
  planId: string
  goal: string
  strategy: string
  plannerSource: 'RULE' | 'LLM' | 'FALLBACK' | string
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | string
  totalDurationMs?: number | null
  steps: TutorExecutionPlanStep[]
}

export interface LocalFileContextPayload {
  filename: string
  extension?: string
  content: string
  sha256?: string
}

export type AgentLoopState =
  | 'CREATED'
  | 'ROUTING'
  | 'PLANNING'
  | 'REASONING'
  | 'ACTING'
  | 'OBSERVING'
  | 'PAUSED_FOR_HITL'
  | 'PAUSED_FOR_STEER'
  | 'CONVERGED'
  | 'STOPPED_BY_BUDGET'
  | 'STOPPED_BY_ERROR'
  | 'CANCELLED'

export type AgentStopCategory =
  | 'NORMAL_CONVERGED'
  | 'SAFETY_OR_BUDGET_LIMIT'
  | 'EXTERNAL_OR_HUMAN_INTERRUPT'
  | 'SYSTEM_ERROR'

export type AgentStopReason =
  | 'FINAL_ANSWER'
  | 'PLAN_COMPLETED'
  | 'MAX_STEPS_EXCEEDED'
  | 'TIME_BUDGET_EXCEEDED'
  | 'TOKEN_BUDGET_EXCEEDED'
  | 'TOOL_CIRCUIT_OPEN'
  | 'LOOP_DETECTED'
  | 'HITL_CONFIRMATION_REQUIRED'
  | 'USER_STEER_ABORT'
  | 'CLIENT_DISCONNECTED'
  | 'KNOWLEDGE_UNAVAILABLE'
  | 'UNRECOVERABLE_ERROR'

export type AgentSteerAction = 'APPEND' | 'REDIRECT' | 'ABORT'

export interface SteerRunRequest {
  action: AgentSteerAction
  instruction?: string
}

export interface SteerRunReceipt {
  runId: string
  steerSeq: number
  action: AgentSteerAction | string
  accepted: boolean
  appliedImmediately: boolean
  message: string
  timestamp: string
}

export interface AgentLoopTransitionEvent {
  runId?: string
  stepIndex: number
  fromState?: AgentLoopState | string | null
  toState: AgentLoopState | string
  stopCategory?: AgentStopCategory | string | null
  stopReason?: AgentStopReason | string | null
  stopReasonLabel?: string | null
  toolName?: string | null
  tokenEstimate?: number
  durationMs?: number
  summary?: string | null
  checkpointSaved?: boolean
  timestamp?: string
}

export interface AgentCheckpointSummary {
  stepIndex: number
  loopState: AgentLoopState | string
  stopReason?: AgentStopReason | string | null
  summary: string
  tokenEstimate: number
  durationMs: number
  hasAgentStateSnapshot: boolean
  timestamp: string
}

export interface RunCheckpointsResponse {
  runId: string
  sessionId?: string | null
  currentState: AgentLoopState | string
  stopReason?: AgentStopReason | string | null
  resumable: boolean
  checkpoints: AgentCheckpointSummary[]
}

export interface ResumeRunRequest {
  fromStepIndex?: number | null
  extraInstruction?: string
}

export interface TutorAgentTraceStep {
  id: string
  kind: 'agent' | 'tool' | string
  agentName: string
  toolName?: string
  phase?: string
  status: 'running' | 'success' | 'asking' | 'empty' | 'blocked' | 'error' | string
  summary: string
  durationMs?: number
  executionMode?: 'PARALLEL_FANOUT' | 'SEQUENTIAL' | string
  parallelGroupId?: string
  wallClockMs?: number
}
export interface WorkspaceFileRevision {
  revision: number
  action: 'CREATED' | 'UPDATED' | 'PATCHED' | string
  summary: string
  diffPreview: string
  addedLines: number
  removedLines: number
  updatedAt: string
}
export interface WorkspaceFileItem {
  filename: string
  extension: '.md' | '.mmd' | '.csv' | '.txt' | string
  sizeBytes: number
  revision: number
  summary: string
  content: string
  lastDiffPreview: string
  addedLines: number
  removedLines: number
  revisions: WorkspaceFileRevision[]
  updatedAt: string
}
export interface WorkspaceFileListResponse {
  sessionId: string
  totalBytes: number
  fileCount: number
  maxFiles: number
  maxSessionBytes: number
  files: WorkspaceFileItem[]
}
export interface WorkspaceSseUpdate {
  sessionId: string
  filename: string
  action: string
  revision: number
  sizeBytes: number
  summary: string
  diffPreview: string
  addedLines: number
  removedLines: number
  updatedAt: string
}
export interface SaveWorkspaceNotePayload {
  courseId: number
  knowledgePointId: number
  sectionId?: number
  title?: string
  tags?: string[]
}
export interface SaveWorkspaceNoteResponse {
  noteId?: number | null
  title: string
  targetPath: string
  summary: string
}
export type HitlActionType =
  | 'CREATE_LEARNING_NOTE'
  | 'CREATE_FLASHCARD'
  | 'ADD_STUDY_PLAN_ITEM'
  | 'SCHEDULE_WRONG_REVIEW'
  | string
export type HitlProposalStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED' | 'FAILED' | string
export interface HitlProposalItem {
  proposalId: string
  sessionId?: string
  actionType: HitlActionType
  actionLabel: string
  toolName: string
  title: string
  summary: string
  payload: Record<string, unknown>
  editableFields: string[]
  status: HitlProposalStatus
  createdAt: string
  expiresAt: string
  remainingSeconds: number
  targetPath?: string
  resultSummary?: string
  resultResourceId?: number
  errorMessage?: string
  rejectionReason?: string
}
export interface ApproveHitlPayload {
  overrides?: Record<string, unknown>
}
export interface RejectHitlPayload {
  reason?: string
}
export interface HitlDecisionResponse {
  proposal: HitlProposalItem
  idempotentReplay: boolean
  memoryRecorded: boolean
}
export interface FeynmanTripleEvidence { subject: string; predicate: string; object: string; score: number }
export interface FeynmanEvaluateRequest {
  knowledgePoint: string
  studentExplanation: string
  courseId?: number
  sessionId?: string
  resetSession?: boolean
}
export interface FeynmanEvaluateResponse {
  knowledgePoint: string
  coveredPoints: string[]
  missingTriples: FeynmanTripleEvidence[]
  misconceptions: string[]
  followUpQuestion: string
  evidenceTriples: FeynmanTripleEvidence[]
  sessionId?: string
  round?: number
  newlyCoveredPoints?: string[]
  cumulativeCoveredPoints?: string[]
  remainingMissingCount?: number
  sessionCompleted?: boolean
}
export interface FeynmanSessionResetResponse {
  sessionId: string
  reset: boolean
}
export interface FixedExperimentCase {
  caseId: string
  question: string
  sourceSection: string
  knowledgePoint: string
  factCountTier?: number | string | null
  learnerScenarioState?: 'PARTIAL_MISSING_LINK' | 'REPEATED_STALL_HIGH_LOAD' | 'VERIFIED_MASTERY' | string | null
  expectedPedagogicalMove?: PedagogicalMoveCode | string | null
}
export interface FixedExperimentSuite { suiteVersion: string; cases: FixedExperimentCase[] }
export interface TutorHintResult { question: string; level: number; content: string; hasEvidence: boolean; evidence: TutorHintEvidence[]; nextLevelAvailable: boolean; source: string }
export interface AdminUserSummary {
  id: number
  username: string
  displayName: string
  role: 'STUDENT' | 'ADMIN'
  enabled: boolean
  createdAt?: string
  completedSections: number
  attemptCount: number
  correctCount: number
  accuracy: number
  averageMastery: number
  openWrongCount: number
  dueReviewCount: number
  activeTokenCount: number
  lastActiveAt?: string
}
export interface AdminUserPage {
  items: AdminUserSummary[]
  total: number
  page: number
  size: number
}
export interface AdminUserProfile {
  account: {
    id: number
    username: string
    displayName: string
    role: 'STUDENT' | 'ADMIN'
    enabled: boolean
    createdAt?: string
    updatedAt?: string
    activeSessionCount: number
  }
  summary: {
    completedSections: number
    totalSections: number
    attemptCount: number
    correctCount: number
    accuracy: number
    averageMastery: number
    openWrongCount: number
    dueReviewCount: number
    aiSessionCount: number
    aiQuestionCount: number
    lastStudiedAt?: string
  }
  courses: {
    courseId: number
    courseName: string
    completedSections: number
    totalSections: number
    lastStudiedAt?: string
  }[]
  knowledgeMastery: {
    pointId: number
    pointName: string
    courseId: number
    courseName: string
    masteryScore: number
    attemptCount: number
    correctCount: number
    lastStudiedAt?: string
  }[]
  wrongQuestions: {
    wrongQuestionId: number
    questionId: number
    courseName: string
    pointName: string
    stem: string
    wrongCount: number
    status: string
    reviewStreak: number
    dueAt?: string
    lastWrongAt?: string
  }[]
  assignments: {
    taskId: number
    taskTitle: string
    groupName: string
    conditionKey: string
    status: 'ASSIGNED' | 'IN_PROGRESS' | 'COMPLETED'
    assignedAt?: string
    startedAt?: string
    completedAt?: string
  }[]
  aiActivity: {
    sessionId: number
    title: string
    userMessageCount: number
    updatedAt?: string
  }[]
}

export type CoverageGapCode = 'NO_QUESTIONS' | 'NO_DIAGNOSIS' | 'NO_MICRO_LESSON' | 'NO_FLASHCARD'

export interface CoverageAuditGap {
  code: CoverageGapCode
  label: string
  actionLabel: string
  targetTab: 'course' | 'question-bank' | 'diagnosis' | 'micro-lessons'
}

export interface CoverageAuditItem {
  knowledgePointId: number
  courseId: number
  courseName: string
  chapterId?: number | null
  chapterName?: string | null
  knowledgePointName: string
  graphEntity: string
  enabled: boolean
  sectionCount: number
  hasDescription: boolean
  questionCount: number
  diagnosisCount: number
  publishedMicroLessonCount: number
  draftMicroLessonCount: number
  flashcardReviewCount: number
  flashcardReady: boolean
  gaps: CoverageAuditGap[]
}

export interface CoverageAuditReport {
  courseId?: number | null
  courseName: string
  ruleDescription: string
  summary: {
    totalPoints: number
    fullyCoveredPoints: number
    missingQuestionsCount: number
    missingDiagnosisCount: number
    missingMicroLessonCount: number
    missingFlashcardCount: number
    coveredQuestionsTotal: number
    coveredDiagnosisTotal: number
    publishedMicroLessonsTotal: number
    flashcardReviewRecordsTotal: number
  }
  items: CoverageAuditItem[]
}

export type UnresolvedQuestionStatus = 'PENDING' | 'RESOLVED'

export type UnresolvedTriageOutcome = 'SKIPPED_CHITCHAT' | 'MATCHED_RESOLVED' | 'ESCALATED'

export interface MatchedTeacherAnswer {
  referenceQuestionId: number
  matchedQuestionText: string
  teacherReply: string
  teacherName: string
  knowledgePointHint?: string | null
  repliedAt?: string | null
  similarityScore: number
}

export interface UnresolvedTriageResult {
  outcome: UnresolvedTriageOutcome
  notice: string
  ticket?: StudentUnresolvedQuestion | null
  matchedAnswer?: MatchedTeacherAnswer | null
}

export interface SubmitUnresolvedQuestionRequest {
  questionText: string
  sessionId?: number
  messageId?: number
  aiFallbackAnswer?: string
  knowledgePointHint?: string
}

export interface StudentUnresolvedQuestion {
  id: number
  studentId?: number
  sessionId?: number | null
  messageId?: number | null
  tutorSessionId?: number | null
  tutorMessageId?: number | null
  questionText: string
  aiFallbackAnswer?: string | null
  knowledgePointHint?: string | null
  status: UnresolvedQuestionStatus
  teacherReply?: string | null
  repliedBy?: number | null
  teacherName?: string | null
  repliedByName?: string | null
  repliedAt?: string | null
  studentRead: boolean
  studentReadAt?: string | null
  createdAt: string
  updatedAt: string
  duplicate?: boolean
}

export interface AdminUnresolvedQuestionItem {
  id: number
  studentId: number
  studentUsername: string
  studentDisplayName: string
  sessionId?: number | null
  messageId?: number | null
  tutorSessionId?: number | null
  tutorMessageId?: number | null
  questionText: string
  aiFallbackAnswer?: string | null
  knowledgePointHint?: string | null
  status: UnresolvedQuestionStatus
  teacherReply?: string | null
  repliedBy?: number | null
  teacherName?: string | null
  repliedByName?: string | null
  repliedAt?: string | null
  studentRead: boolean
  studentReadAt?: string | null
  createdAt: string
  updatedAt: string
}

export interface TeacherQaNoteSeedResult {
  noteId: number
  knowledgePointId: number
  alreadyExists: boolean
  message: string
}

export interface TeacherQaFlashcardSeedResult {
  knowledgePointId: number
  knowledgePointName: string
  alreadyExists: boolean
  message: string
}

export interface AdminUnresolvedQuestionSummary {
  pendingCount: number
  resolvedCount: number
  totalCount: number
  items: AdminUnresolvedQuestionItem[]
}

export interface TeacherQaExtractRequest {
  questionId?: number
  questionText: string
  teacherReply: string
  knowledgePointHint?: string
  subjectName?: string
}

export interface TeacherQaCandidateTriple {
  key: string
  subject: string
  predicate: string
  object: string
  confidence: number
  evidenceQuote?: string | null
  alreadyInGraph: boolean
  hasBlockingConflict: boolean
  flags?: string[]
  conflictDetail?: string | null
  canonicalSubjectSuggestion?: string | null
  canonicalObjectSuggestion?: string | null
  recommended: boolean
}

export interface TeacherQaExtractResponse {
  questionId?: number | null
  targetSpaceId: number
  sourceMode: 'LLM_ASSISTED' | 'RULE_FALLBACK' | string
  graphSnapshotAvailable: boolean
  candidates: TeacherQaCandidateTriple[]
}

export interface TeacherQaGraphUpsertTriplePayload {
  subject: string
  predicate: string
  object: string
  evidenceQuote?: string
}

export interface TeacherQaGraphUpsertRequest {
  subjectName?: string
  triples: TeacherQaGraphUpsertTriplePayload[]
}

export interface TeacherQaGraphFailedItem {
  subject: string
  predicate: string
  object: string
  reason: string
}

export interface TeacherQaGraphUpsertResponse {
  questionId: number
  spaceId: number
  sourceDocument: string
  insertedVertices: number
  insertedEdges: number
  skippedDuplicates: number
  failedItems?: TeacherQaGraphFailedItem[]
  affectedEntities?: string[]
}

export interface TeacherReplySsePayload {
  questionId: number
  questionSummary: string
  teacherReply: string
  teacherName: string
  repliedAt: string
  unreadCount: number
}

export type DiagnosisProfileType =
  | 'COLD_START'
  | 'FOUNDATION_WEAK'
  | 'CRITICAL_CHAIN_WEAK'
  | 'SINGLE_CONCEPT_FUZZY'
  | 'APPLICATION_GAP'
  | 'IMBALANCED_STUDY'
  | 'THRESHOLD_CRITICAL'
  | 'STEADY_MASTERED'

export interface DiagnosisProfileResult {
  profileType: DiagnosisProfileType | string
  profileLabel: string
  reason: string
  evidencePoints: string[]
}

export interface DiagnosisPriorityBreakdown {
  rawOutdeg: number
  outdegContribution: number
  gapContribution: number
  prereqReadyContribution: number
}

export interface CognitivePathNode {
  stepOrder: number
  knowledgePointId: number
  courseId: number
  name: string
  graphEntity: string
  thetaPercent: number
  objectiveScorePercent: number
  feynmanScorePercent?: number | null
  roleCode: 'PREREQ_FIX' | 'WEAK_TARGET' | 'RETENTION_GUARD' | string
  roleLabel: string
  priorityScore: number
  priorityBreakdown: DiagnosisPriorityBreakdown
  prerequisiteNames: string[]
  actionType: string
  actionLabel: string
  recommendedResource: string
  actionRoute: string
  estimatedMinutes: number
  reviewUrgency: ReviewUrgency | string
}

export interface LearningGuidanceStepAdvice {
  knowledgePoint: string
  focus: string
  resourceTip: string
}

export interface LearningGuidanceView {
  overview: string
  stepAdvice: LearningGuidanceStepAdvice[]
  encouragement: string
  source: 'LLM_GROUNDED' | 'RULE_FALLBACK' | string
  evidenceHighlights: string[]
}

export interface RediagnosisNodeDelta {
  knowledgePointId: number
  knowledgePointName: string
  beforePercent: number
  afterPercent: number
  deltaPercent: number
  outcome: 'RESOLVED' | 'NEEDS_REINFORCEMENT' | 'IMPROVING' | string
  outcomeLabel: string
  adjustedActionLabel: string
  adjustedResource: string
  adjustedRoute: string
  explanation: string
}

export interface RediagnosisReport {
  cycleId: number
  rediagnosedAt: string
  averageGain: number
  resolvedWeakCount: number
  totalTargetCount: number
  summary: string
  nodeDeltas: RediagnosisNodeDelta[]
}

export interface DiagnosisCycleSummary {
  cycleId: number | null
  status: string
  thresholdPercent: number
  createdAt: string
  rediagnosedAt?: string | null
  averageGain?: number | null
  resolvedWeakCount: number
  latestRediagnosis?: RediagnosisReport | null
}

export interface CognitiveNodeState {
  knowledgePointId: number
  courseId: number
  chapterId?: number | null
  name: string
  graphEntity: string
  sortOrder?: number | null
  prerequisiteIds: number[]
  theta: number
  thetaPercent: number
  objectiveScorePercent: number
  feynmanScorePercent?: number | null
  peakMasteryPercent: number
  effectiveMasteryPercent: number
  daysSinceLastPractice: number
  reviewUrgency: ReviewUrgency | string
  attemptCount: number
  unmasteredWrongCount: number
  highDifficultyErrorCount: number
  feynmanMisconceptionCount: number
  weak: boolean
  sectionCompleted: boolean
  sectionId?: number | null
  sectionTitle?: string | null
  microLessonId?: number | null
  microLessonTitle?: string | null
  flashcardReviewCount: number
  flashcardDue: boolean
}

export interface ChapterMasterySummary {
  chapterId: number
  chapterName: string
  sortOrder: number
  masteredCount: number
  totalCount: number
  averageMasteryPercent: number
}

export interface CognitiveDiagnosisPathwayResponse {
  courseId: number
  courseName: string
  thresholdPercent: number
  profile: DiagnosisProfileResult
  nodeStates?: CognitiveNodeState[]
  rankedWeakNodes: CognitivePathNode[]
  pathwaySteps: CognitivePathNode[]
  cycleDetected: boolean
  guidance: LearningGuidanceView
  activeCycle?: DiagnosisCycleSummary | null
  prunedMasteredCount?: number
  estimatedSavedMinutes?: number
  chapterSummaries?: ChapterMasterySummary[]
}

export interface FeynmanDiagnosisRecordPayload {
  knowledgePointId?: number
  knowledgePointName?: string
  courseId?: number
  coveredCount: number
  missingCount: number
  misconceptionCount: number
}

export interface FeynmanDiagnosisRecordResponse {
  id: number
  knowledgePointId: number
  knowledgePointName: string
  comprehensionScore: number
  createdAt: string
}

export interface StudyPortfolioDiagnosis {
  cycleId: number
  courseId: number
  courseName: string
  profileType: string
  profileLabel: string
  status: string
  thresholdPercent: number
  averageGain?: number | null
  resolvedWeakCount: number
  overview: string
  encouragement: string
  evidenceHighlights: string[]
  updatedAt?: string | null
}

export interface StudyPortfolioRetentionWarning {
  pointId: number
  pointName: string
  currentMastery: number
  peakMastery: number
  effectiveMastery: number
  daysSinceLastPractice: number
  reviewUrgency: ReviewUrgency | string
  attempts: number
  correct: number
  dueReviewCount: number
}

export interface StudyPortfolioWrongItem {
  wrongId: number
  questionId: number
  courseId: number
  courseName: string
  pointId?: number | null
  pointName: string
  questionType: string
  stem: string
  wrongCount: number
  status: string
  lastWrongAt?: string | null
  errorType: string
  rootCause: string
  conceptContrast: string
  relatedTriples: string[]
}

export interface StudyPortfolioFeynmanRecord {
  recordId: number
  pointId: number
  pointName: string
  courseId: number
  courseName: string
  coveredCount: number
  missingCount: number
  misconceptionCount: number
  comprehensionScore: number
  guidanceHint: string
  createdAt?: string | null
}

export interface StudyPortfolioNoteItem {
  noteId: number
  title: string
  content: string
  tags: string[]
  courseId?: number | null
  courseName: string
  pointId?: number | null
  targetName: string
  sectionId?: number | null
  updatedAt?: string | null
}

export interface StudyPortfolioBookmarkItem {
  targetType: string
  targetId: number
  title: string
  courseId: number
  courseName: string
  pointId?: number | null
  pointName: string
  graphEntity: string
  createdAt?: string | null
}

export interface StudyPortfolio {
  from: string
  to: string
  days: number
  courseId?: number | null
  courseName: string
  generatedAt: string
  reading: LearningReport['reading']
  practice: LearningReport['practice']
  reviews: LearningReport['reviews']
  plans: LearningReport['plans']
  diagnosisClosure?: LearningReportDiagnosisClosure | null
  wrongRemediation?: LearningReportWrongRemediation | null
  diagnosis?: StudyPortfolioDiagnosis | null
  retentionWarnings: StudyPortfolioRetentionWarning[]
  wrongQuestions: StudyPortfolioWrongItem[]
  feynmanRecords: StudyPortfolioFeynmanRecord[]
  notes: StudyPortfolioNoteItem[]
  bookmarks: StudyPortfolioBookmarkItem[]
}

export interface AgentObservabilityRuntime {
  agentscopeEnabled: boolean
  sessionStoreMode: 'redis' | 'memory' | string
  studioEnabled: boolean
  studioStatus: 'DISABLED' | 'CONNECTING' | 'CONNECTED' | 'DEGRADED' | string
  studioUrlConfigured: boolean
  studioProject: string
  droppedStudioReports: number
  lastStudioReportAt?: string | null
  lastStudioErrorSummary?: string | null
}

export interface AgentObservabilitySummary {
  totalRuns: number
  successRuns: number
  failedRuns: number
  degradedRuns: number
  avgDurationMs: number
  p95DurationMs: number
  totalEstimatedTokens: number
  socraticRuns: number
  socraticRatio: number
  feynmanRuns: number
  feynmanConvergedCount: number
  parallelFanoutRuns?: number
  avgFanoutWallClockMs?: number
  workspaceFileOperations?: number
  routedRuns?: number
  prunedToolCallsTotal?: number
  planRuns?: number
  ttftP50Ms?: number
  ttftP95Ms?: number
}

export interface AgentIntentStat {
  intent: string
  displayLabel: string
  invocations: number
}

export interface AgentSubAgentStat {
  agentName: string
  displayLabel: string
  invocations: number
}

export interface AgentToolStat {
  toolName: string
  displayLabel: string
  calls: number
  successCalls: number
  errorCalls: number
  blockedCalls: number
  askingCalls: number
  successRate: number
  avgDurationMs: number
  p95DurationMs: number
}

export interface AgentHitlMetrics {
  totalProposals: number
  pendingCount: number
  approvedCount: number
  rejectedCount: number
  expiredCount: number
  failedCount: number
  approvalRate: number
}

export interface AgentRecentTraceItem {
  traceId: string
  anonSessionTag: string
  activityType: string
  engine: string
  socraticMode: boolean
  delegatedAgents: string[]
  toolCount: number
  durationMs: number
  estimatedTokens: number
  status: 'SUCCESS' | 'DEGRADED' | 'ERROR' | string
  hitlActionType?: string | null
  hitlOutcome?: string | null
  timestamp: string
  routedIntent?: string | null
  routeSource?: string | null
  prunedToolCount?: number | null
  planStatus?: string | null
  runId?: string | null
  stopReason?: AgentStopReason | string | null
  scaffoldTransition?: string | null
}

export interface AgentBulkheadDomainStat {
  domain: string
  displayLabel: string
  maxConcurrent: number
  activeCount: number
  waiterCount: number
  acceptedCount: number
  rejectedCount: number
  p95WaitMs: number
}

export interface AgentToolGovernanceMetrics {
  preValidationRejects: number
  transientErrors: number
  validationErrors: number
  fatalErrors: number
  retryAttempts: number
  retrySuccesses: number
  loopDetections: number
  circuitBreaks: number
}

export interface AgentContextOffloadMetrics {
  offloadCount: number
  offloadReadCount: number
  totalOffloadedChars: number
}

export interface AgentContextCompactionMetrics {
  triggeredCount: number
  droppedMessagesTotal: number
  charsBeforeTotal: number
  charsAfterTotal: number
  asyncRuns: number
  asyncSuccesses: number
  asyncFallbacks: number
}

export interface AgentCheckpointSteerMetrics {
  checkpointSaves: number
  steerAppendCount: number
  steerRedirectCount: number
  steerAbortCount: number
  resumeAttempts: number
  resumeSuccesses: number
}

export interface AgentRuntimeResilienceMetrics {
  bulkheads: AgentBulkheadDomainStat[]
  stopReasons: Record<string, number>
  toolGovernance: AgentToolGovernanceMetrics
  contextOffload: AgentContextOffloadMetrics
  checkpointAndSteer: AgentCheckpointSteerMetrics
  contextCompaction?: AgentContextCompactionMetrics | null
}

export type PedagogicalMoveCode =
  | 'DIRECT_EXPLAIN'
  | 'FOUNDATION_EXPLAIN_THEN_CHECK'
  | 'TARGETED_LINK_PROBE'
  | 'CONTRASTIVE_CHOICE_HINT'
  | 'BUDGET_BAILOUT_EXPLAIN'

export type PedagogicalOverrideMode =
  | 'AUTO'
  | 'DIRECT_EXPLAIN'
  | 'TARGETED_PROBE'
  | 'SOCRATIC'
  | 'ERROR_DIAGNOSIS'
  | 'ANALOGY'
  | 'EXAM_SPRINT'

export interface MetacognitiveScaffoldView {
  stage: 'NONE' | 'PLANNING' | 'MONITORING' | 'ADJUSTING' | 'FADED' | string
  stageLabel: string
  automationBiasGuarded: boolean
  stallCount: number
  completedCycles: number
  summary: string
  adaptationMode?: 'LOAD_REDUCED_CHUNKED' | 'MISCONCEPTION_TARGETED' | 'EXPERTISE_FAST_FADE' | string | null
  learnerSignalBasis?: string | null
  pedagogicalMove?: PedagogicalMoveCode | string | null
  pedagogicalMoveLabel?: string | null
  understandingScore?: number | null
  interactionLoadScore?: number | null
  probeTurnCount?: number | null
  maxProbeTurns?: number | null
  targetLinkHint?: string | null
  quickReplyChips?: string[] | null
  canBailoutToExplain?: boolean | null
  selfBridgedThisTurn?: boolean | null
}

export interface AgentScaffoldingMetrics {
  planningTurns: number
  monitoringTurns: number
  adjustingTurns: number
  fadedTurns: number
  automationBiasInterceptions: number
  completedPmaLoops: number
  stageTransitions?: Record<string, number>
  loadReducedTurns?: number
  misconceptionTargetedTurns?: number
  expertiseFastFadeTurns?: number
  stallRecoveryRate?: number
  pedagogicalMoves?: Record<string, number>
  selfBridgedLoops?: number
  budgetBailoutLoops?: number
  userDirectSkipLoops?: number
  selfBridgedRate?: number
  avgTurnsToConvergence?: number
}

export interface AgentFaithfulnessMetrics {
  auditedRuns: number
  verifiedRuns: number
  cautionRuns: number
  contradictionAlertRuns: number
  avgSymbolicEntailment: number
  avgContradictionRate: number
  avgNetFidelity: number
  avgTripleCoverage: number
  directionInversionCount: number
  negationConflictCount: number
  qualifierOmittedCount: number
  unsupportedNumberCount: number
  cragCorrectCount?: number
  cragAmbiguousCount?: number
  cragIncorrectRewrittenCount?: number
  cragIncorrectFallbackCount?: number
  patchTriggeredCount?: number
  patchEmittedCount?: number
}

export interface AgentCalibrationMetrics {
  totalChecks: number
  correctCount: number
  illusionOfCompetenceCount: number
  underconfidentCount: number
  meanAbsoluteCalibrationError: number
  meanBrierScore: number
  overconfidenceRate: number
}

export interface JolTestedTriple {
  subject: string
  predicate: string
  object: string
}

export interface JolCalibrationRequest {
  sessionId?: string
  knowledgePoint: string
  confidencePercent: number
  correct: boolean
  testedTriple?: JolTestedTriple
}

export interface JolCalibrationResponse {
  quadrant: 'CALIBRATED_MASTERY' | 'UNDERCONFIDENT_MASTERY' | 'ILLUSION_OF_COMPETENCE' | 'CALIBRATED_GAP' | string
  quadrantLabel: string
  confidence: number
  signedBias: number
  absoluteError: number
  brierScore: number
  feedbackMessage: string
  gapQueuedForFollowUp: boolean
}

export type TuteeBeliefStatus = 'LEARNED' | 'MISCONCEIVED' | 'UNTESTED' | string

export interface TuteeBeliefEdge {
  key: string
  subject: string
  predicate: string
  object: string
  status: TuteeBeliefStatus
  currentClaim: string
}

export interface TeachingHelperFeedback {
  patternCode: 'COMMANDING' | 'UNDER_TEACHING' | 'CONSTRUCTIVE' | string
  patternLabel: string
  tone: 'warning' | 'positive' | string
  guidance: string
  suggestedPrompts: string[]
}

export interface FeynmanTuteeChallengeRequest {
  knowledgePoint: string
  sessionId?: string
  nextRound?: boolean
}

export interface FeynmanTuteeChallengeResponse {
  available: boolean
  sessionId: string
  round: number
  knowledgePoint: string
  tuteeNote: string
  tuteeQuestion: string
  hintPrompt: string
  beliefGraph?: TuteeBeliefEdge[]
  masteredEdgeCount?: number
  totalEdgeCount?: number
}

export interface FeynmanTuteeVerifyRequest {
  sessionId: string
  knowledgePoint: string
  studentCritique: string
}

export interface FeynmanTuteeVerifyResponse {
  sessionId: string
  round: number
  knowledgePoint: string
  errorDetected: boolean
  conceptRepaired: boolean
  coveredCount: number
  missingCount: number
  misconceptionCount: number
  comprehensionScore: number
  flawTypeLabel: string
  groundTruthTriple: {
    subject: string
    predicate: string
    object: string
    score: number
  }
  tuteeReply: string
  diagnosticFeedback: string
  canTryAnotherFlaw: boolean
  beliefGraph?: TuteeBeliefEdge[]
  masteredEdgeCount?: number
  totalEdgeCount?: number
  teachingHelper?: TeachingHelperFeedback | null
  followUpThoughtQuestion?: string | null
}

export interface FeynmanTuteeQuizRequest {
  sessionId: string
  knowledgePoint: string
}

export interface FeynmanTuteeQuizOption {
  key: string
  text: string
}

export interface FeynmanTuteeQuizItem {
  index: number
  targetRelationLabel: string
  stem: string
  options: FeynmanTuteeQuizOption[]
  tuteeSelectedKey: string
  tuteeCorrect: boolean
  beliefStatusUsed: TuteeBeliefStatus
  tuteeReasoning: string
  remediationTip?: string | null
}

export interface FeynmanTuteeQuizResponse {
  sessionId: string
  knowledgePoint: string
  totalQuestions: number
  correctCount: number
  masteryScorePercent: number
  allPassed: boolean
  summaryText: string
  items: FeynmanTuteeQuizItem[]
}

export interface PedagogicalDimensionView {
  code: string
  label: string
  score: number
  maxScore: number
}

export interface PedagogicalRubricView {
  overallScore: number
  passed: boolean
  coachingHint: string
  dimensions: PedagogicalDimensionView[]
}

export interface FullTextEvidenceView {
  docType: string
  docTypeLabel: string
  title: string
  snippet: string
  score: number
}

export interface AgentSemanticCacheMetrics {
  hits: number
  misses: number
  hitRate: number
}

export interface AgentPedagogicalRubricMetrics {
  auditedRuns: number
  passedRuns: number
  avgScore: number
  passRate: number
  dimensionAverages: Record<string, number>
}

export interface AgentObservabilityOverview {
  runtime: AgentObservabilityRuntime
  summary: AgentObservabilitySummary
  subAgents: AgentSubAgentStat[]
  tools: AgentToolStat[]
  hitl: AgentHitlMetrics
  recentTraces: AgentRecentTraceItem[]
  complianceNotice: string
  generatedAt: string
  intents?: AgentIntentStat[]
  runtimeResilience?: AgentRuntimeResilienceMetrics | null
  scaffolding?: AgentScaffoldingMetrics | null
  faithfulness?: AgentFaithfulnessMetrics | null
  calibration?: AgentCalibrationMetrics | null
  pedagogyLabStats?: PedagogyLabStat[]
  semanticCache?: AgentSemanticCacheMetrics | null
  pedagogicalRubric?: AgentPedagogicalRubricMetrics | null
}

export type PptPipelineJobStatus =
  | 'QUEUED'
  | 'PARSING'
  | 'EXTRACTING'
  | 'DRAFTING'
  | 'PENDING_REVIEW'
  | 'COMMITTING'
  | 'COMPLETED'
  | 'DEGRADED_EXPORT_PENDING'
  | 'FAILED'
  | 'CANCELLED'
  | 'EXPIRED'

export interface PptSlidePayload {
  slideNo: number
  title: string
  bodyText: string
  notesText: string
  charCount: number
}

export interface PptExtractedTripleDraft {
  id?: string
  subject: string
  predicate: string
  object: string
  confidence: number
  graphStatus?: 'NEW' | 'EXISTS_IN_GRAPH' | 'FAILED' | string
  selected: boolean
  sourceDocument?: string
  section?: string
  slideNumbers: number[]
  evidenceQuote?: string
  subjectName?: string
  evidenceStatus?: 'VERBATIM_MATCHED' | 'MODEL_SUMMARY' | 'NONE' | 'MANUAL' | string
  guardFlags?: string[]
  candidateStage?: 'ITER2_PRIMARY' | 'PASS1_RECOVERY' | 'MANUAL' | string
  conflictDetail?: string | null
  canonicalSubjectSuggestion?: string | null
  canonicalObjectSuggestion?: string | null
}

export interface PptContentBlockDraft {
  heading: string
  paragraphs: string[]
}

export interface PptResourceDraft {
  title: string
  url: string
  description: string
}

export interface PptKnowledgePointDraft {
  tempKey: string
  title: string
  graphEntity: string
  summary: string
  prerequisitesTempKeys: string[]
  sectionTitle: string
  objectives: string[]
  contentBlocks: PptContentBlockDraft[]
  resources: PptResourceDraft[]
}

export interface PptChapterDraft {
  chapterTitle: string
  description: string
  sortOrder?: number | null
  knowledgePoints: PptKnowledgePointDraft[]
}

export interface PptOptionDraft {
  key: string
  text: string
}

export interface PptQuestionDraft {
  knowledgePointTempKey: string
  questionType: 'SINGLE' | 'MULTIPLE' | 'TRUE_FALSE' | string
  stem: string
  options: PptOptionDraft[]
  answer: string[]
  explanation: string
  difficulty?: number | null
  included?: boolean
}

export interface PptCourseDraft {
  mode: 'CREATE_NEW' | 'ATTACH_EXISTING' | string
  existingCourseId?: number | null
  targetSpaceId: number
  courseCode: string
  courseTitle: string
  term: string
  description: string
  sourceFilename: string
  versionName: string
}

export interface PptPipelineStats {
  totalSlides: number
  parsedSlides: number
  chunkCount: number
  rawTripleCount: number
  filteredSelfLoops: number
  deduplicatedCount: number
  existingGraphCount: number
  newTripleCount: number
  chaptersCount: number
  knowledgePointsCount: number
  questionsCount: number
  durationMs: number
  verbatimMatchedCount?: number
  guardFlaggedCount?: number
  recoveryCandidateCount?: number
}

export interface PptPipelineReviewDraft {
  courseDraft: PptCourseDraft
  chapters: PptChapterDraft[]
  questionDrafts: PptQuestionDraft[]
  triples: PptExtractedTripleDraft[]
  slidePreviews: PptSlidePayload[]
  stats: PptPipelineStats
}

export interface PptPipelineFailedTripleItem {
  subject: string
  predicate: string
  object: string
  reason: string
}

export interface PptPipelineCommitOutcome {
  courseId: number
  courseCode: string
  courseTitle: string
  targetSpaceId: number
  chaptersCreated: number
  knowledgePointsCreated: number
  sectionsCreated: number
  questionVersionId?: number | null
  questionVersionStatus: string
  questionsCreated: number
  graphSyncStatus: 'SYNCED' | 'SKIPPED_NO_TRIPLES' | 'DEGRADED_EXPORT_PENDING' | string
  graphSyncMessage: string
  insertedVertices: number
  insertedEdges: number
  skippedDuplicates: number
  failedTriples: PptPipelineFailedTripleItem[]
  pendingExportTriples: PptExtractedTripleDraft[]
}

export interface PptPipelineJobSummary {
  jobId: string
  status: PptPipelineJobStatus
  progressPercent: number
  currentStage: string
  stageMessage: string
  sourceFilename: string
  subjectTag: string
  targetSpaceId: number
  createdAt: string
  updatedAt: string
  expiresAt?: string | null
  errorMessage?: string | null
  commitOutcome?: PptPipelineCommitOutcome | null
}

export interface PptPipelineJobView extends PptPipelineJobSummary {
  traceId: string
  draft?: PptPipelineReviewDraft | null
  pendingExportTriples?: PptExtractedTripleDraft[]
}

export interface PptPipelineCommitRequest {
  courseDraft: PptCourseDraft
  chapters: PptChapterDraft[]
  questionDrafts: PptQuestionDraft[]
  approvedTriples: PptExtractedTripleDraft[]
}

export type EpisodicMisconceptionSource =
  | 'JOL_ILLUSION'
  | 'JOL_GAP'
  | 'TUTEE_BLIND_SPOT'
  | 'WRONG_QUESTION_MICRO_CHECK'
  | 'EAPD_MISCONCEPTION'
  | string

export interface EpisodicMisconceptionEntry {
  entryId: string
  subject: string
  predicate: string
  object: string
  tripleKey: string
  knowledgePoint: string
  source: EpisodicMisconceptionSource
  sourceLabel: string
  occurrenceCount: number
  verifiedCount: number
  targetVerifyCount: number
  updatedAt: string
  firstObservedAt?: string
  invalidatedAt?: string | null
  relapseCount?: number
  linkedEntryIds?: string[]
  evolutionStatus?: 'ACTIVE' | 'RESOLVED' | 'RELAPSED' | string
}

export interface EpisodicMemorySnapshot {
  activeEntries: EpisodicMisconceptionEntry[]
  totalGraduatedCount: number
  updatedAt: string
  resolvedHistory?: EpisodicMisconceptionEntry[]
}

export interface MemoryInteractionPayload {
  subject: string
  predicate: string
  object: string
  knowledgePoint?: string
  correct: boolean
  source?: string
}

export interface MemoryInteractionResponse {
  graduated: boolean
  activeCount: number
  totalGraduatedCount: number
  snapshot: EpisodicMemorySnapshot
}

export interface GoldenEvalCaseFailure {
  caseId: string
  suiteKey: string
  description: string
  expected: string
  actual: string
}

export interface GoldenEvalSuiteMetrics {
  suiteKey: string
  suiteLabel: string
  primaryMetricLabel: string
  totalCases: number
  passedCases: number
  accuracy: number
  precision: number
  recall: number
  f1Score: number
  durationMs: number
}

export interface GoldenEvalReport {
  benchmarkVersion: string
  evaluatedAt: string
  totalCases: number
  passedCases: number
  passRate: number
  macroF1: number
  durationMs: number
  suites: GoldenEvalSuiteMetrics[]
  failures: GoldenEvalCaseFailure[]
}

export interface GoldenEvalEnvelope {
  available: boolean
  report?: GoldenEvalReport | null
}

// === 八项顶会前沿创新契约 ===

export type TeacherQaDraftStrategy = 'SOCRATIC_PROBE' | 'MISCONCEPTION_CONTRAST' | 'STEPWISE_SCAFFOLD'
export interface TeacherQaDraftRequest {
  questionId?: number | null
  questionText: string
  knowledgePointHint?: string
  strategy?: TeacherQaDraftStrategy
  learnerWeakContext?: string
}
export interface TeacherQaDraftResponse {
  strategy: TeacherQaDraftStrategy | string
  strategyLabel: string
  draftReply: string
  pedagogicalMoves: string[]
  groundedTriples: string[]
  source: 'LLM' | 'RULE_FALLBACK' | string
  fallbackReason?: string
}

export type VariantBloomLevel = 'REMEMBER' | 'UNDERSTAND' | 'APPLY' | 'ANALYZE'
export interface GenerateVariantDraftsRequest {
  courseId: number
  knowledgePointId: number
  knowledgePointName: string
  bloomLevel: VariantBloomLevel
  count: number
}
export interface VariantOptionItem { key: string; text: string }
export interface VariantDistractorRationale {
  optionKey: string
  flawType: string
  flawLabel: string
  rationale: string
}
export interface VariantDifficultySignals {
  bloomLevel: string
  bloomLabel: string
  bloomWeight: number
  subgraphTripleCount: number
  entityDegree: number
  distractorPlausibility: number
  estimatedDifficulty: number
}
export interface VariantQuestionDraft {
  draftId: string
  courseId: number
  knowledgePointId: number
  type: string
  stem: string
  options: VariantOptionItem[]
  answer: string[]
  explanation: string
  difficulty: number
  bloomLevel: string
  sourceTriple: string
  difficultySignals: VariantDifficultySignals
  distractorRationales: VariantDistractorRationale[]
}
export interface VariantQuestionDraftResponse {
  courseId: number
  knowledgePointId: number
  knowledgePointName: string
  bloomLevel: string
  source: 'LLM_REFINED' | 'RULE_FALLBACK' | string
  graphTripleCount: number
  drafts: VariantQuestionDraft[]
  importJsonPreview: Array<Record<string, unknown>>
  notice: string
}

export interface ConceptTrajectoryEntry {
  conceptName: string
  turnsObserved: number
  latestUnderstandingScore: number
  emaUnderstandingScore: number
  trend: 'IMPROVING' | 'STABLE' | 'NEEDS_REINFORCEMENT' | string
  lastAction: string
  updatedAt: string
}
export interface DialogueTrajectorySnapshot {
  entries: ConceptTrajectoryEntry[]
  totalConceptsTracked: number
  methodologyNote: string
  updatedAt: string
}

export interface SimulacraArmSummary {
  armKey: string
  armLabel: string
  avgFinalUnderstanding: number
  avgDeltaUnderstanding: number
  avgInteractionLoad: number
  misconceptionRepairRate: number
  overloadRate: number
  avgConvergedTurn: number
}
export interface SimulacraPersonaTrace {
  personaCode: string
  personaLabel: string
  armKey: string
  armLabel: string
  finalUnderstanding: number
  deltaUnderstanding: number
  avgInteractionLoad: number
  misconceptionRepaired: boolean
  overloadTriggered: boolean
  convergedTurn: number
}
export interface SimulacraReport {
  version: string
  simulatedAt: string
  personaCount: number
  turnsPerPersona: number
  totalSimulatedTurns: number
  armSummaries: SimulacraArmSummary[]
  matrix: SimulacraPersonaTrace[]
  latexTable: string
  boundaryNote: string
}
export interface SimulacraEnvelope {
  available: boolean
  report?: SimulacraReport | null
}

export interface ConceptMapStudentEdge {
  source: string
  relation: string
  target: string
}
export interface ConceptMapReferenceEdge {
  subject: string
  predicate: string
  object: string
}
export interface ConceptMapChallengeResponse {
  challengeId: string
  topic: string
  anchorConcept: string
  conceptNodes: string[]
  suggestedRelations: string[]
  referenceEdgeCount: number
  available: boolean
  notice: string
}
export interface ConceptMapEdgeVerdict {
  source: string
  relation: string
  target: string
  status: 'MATCHED' | 'REVERSED_DIRECTION' | 'RELATION_MISMATCH' | 'EXTRANEOUS_OR_WRONG' | string
  suggestion: string
}
export interface ConceptMapEvaluationResponse {
  challengeId: string
  topic: string
  evaluation: {
    topologyType: string
    topologyLabel: string
    topologyDescription: string
    connectivityRatio: number
    avgDegree: number
    crossLinkCount: number
    alignmentScore: number
    matchedCount: number
    reversedCount: number
    relationMismatchCount: number
    extraneousCount: number
    missingCount: number
    edgeVerdicts: ConceptMapEdgeVerdict[]
    missingKeyEdges: ConceptMapReferenceEdge[]
    summaryFeedback: string
  }
  feynmanCompatibleCovered: number
  feynmanCompatibleMissing: number
  feynmanCompatibleMisconceptions: number
}

export interface GoalSkillGapRequest {
  courseId?: number
  goalText?: string
  targetKnowledgePointIds?: number[]
  budgetMinutes?: number
}
export interface SkillGapStep {
  stepOrder: number
  knowledgePointId: number
  courseId: number
  name: string
  roleCode: string
  roleLabel: string
  thetaPercent: number
  estimatedMinutes: number
  planType: 'REVIEW' | 'READING' | 'PRACTICE' | string
  actionLabel: string
  actionRoute: string
  reason: string
  withinBudget: boolean
}
export interface GoalSkillGapResponse {
  goalText: string
  budgetMinutes: number
  mappingMode: string
  matchedTargetNames: string[]
  totalClosureCount: number
  masteredSkipCount: number
  gapSkillCount: number
  plannedMinutes: number
  savedMinutes: number
  goalReadinessPercent: number
  sprintSteps: SkillGapStep[]
  overflowSteps: SkillGapStep[]
  summaryNote: string
}

export interface CaseCriterionOverview {
  criterionId: string
  dimensionLabel: string
  maxPoints: number
}
export interface CasePromptResponse {
  promptId: string
  topic: string
  scenarioText: string
  maxTotalScore: number
  rubricDimensions: CaseCriterionOverview[]
  available: boolean
  notice: string
}
export interface CaseCriterionResult {
  criterionId: string
  dimension: string
  dimensionLabel: string
  title: string
  maxPoints: number
  earnedPoints: number
  status: 'FULL' | 'PARTIAL' | 'MISSING' | 'CONTRADICTED' | string
  matchedEvidence: string
  gapHint: string
}
export interface EvaluateCaseResponse {
  promptId: string
  topic: string
  report: {
    totalScore: number
    maxTotalScore: number
    fullCount: number
    partialCount: number
    missingCount: number
    contradictedCount: number
    criterionResults: CaseCriterionResult[]
    brokenLinks: string[]
    summaryFeedback: string
  }
  coachingNote: string
  coachingSource: string
}

export interface DebateTopicOption {
  topicId: string
  title: string
  proConcept: string
  conConcept: string
  tradeOffPrompt: string
}
export interface SpeakerStatement {
  roleName: string
  stanceConcept: string
  argumentText: string
  evidenceTriples: string[]
}
export interface StartDebateResponse {
  debateId: string
  title: string
  advocate: SpeakerStatement
  reviewer: SpeakerStatement
  guidingQuestion: string
  source: string
}
export interface DebateVerdictResponse {
  debateId: string
  tradeOffScore: number
  mentionsPro: boolean
  mentionsCon: boolean
  citedEvidenceCount: number
  uncoveredConstraints: string[]
  feedback: string
  source: string
}

export interface MmdDiagnosticIssue {
  code: string
  severity: 'ERROR' | 'WARN' | 'INFO' | string
  summary: string
  hint: string
  relatedNodes: string[]
}
export interface MmdDiagnoseResponse {
  topic: string
  graphAvailable: boolean
  evidenceCount: number
  evidenceTriples: string[]
  diagnostic: {
    diagramType: string
    syntaxValid: boolean
    nodeCount: number
    edgeCount: number
    score: number
    conceptCoverage: number
    coveredConcepts: string[]
    missingConceptHints: string[]
    issues: MmdDiagnosticIssue[]
    socraticPrompts: string[]
  }
}

export interface ClinicCodeLine {
  lineNo: number
  text: string
}
export interface ClinicCasePublicView {
  caseId: string
  title: string
  language: string
  difficulty: string
  scenario: string
  lines: ClinicCodeLine[]
  principleOptions: string[]
}
export interface ClinicEvaluateResponse {
  evaluation: {
    caseId: string
    score: number
    principleMatched: boolean
    expectedPrinciple: string
    matchedLines: number[]
    missedLines: number[]
    lineF1: number
    matchedKeywords: string[]
    missedKeywords: string[]
    diagnosisSummary: string
    beforeSnippet: string
    afterSnippet: string
    counterfactualExplanation: string
    relatedConcepts: string[]
  }
  graphAvailable: boolean
  evidenceTriples: string[]
}

export interface FadedExampleOption {
  key: string
  text: string
}
export interface FadedExampleStage1Step {
  stepOrder: number
  subject: string
  predicate: string
  object: string
  explanation: string
}
export interface FadedExampleGenerateResponse {
  sessionId: string
  topic: string
  graphAvailable: boolean
  stage1Chain: FadedExampleStage1Step[]
  stage2Prompt: string
  stage2Options: FadedExampleOption[]
  stage3Prompt: string
  stage3Options: FadedExampleOption[]
  academicNote: string
}
export interface FadedExampleVerifyResponse {
  sessionId: string
  stage: number
  correct: boolean
  feedback: string
  expectedHint: string
}

export interface MisconceptionOverlayNode {
  knowledgePointId: number
  knowledgePointName: string
  averageMastery: number
  wrongCount: number
  wrongLearners: number
  commonErrorType: string
  stuckTriple: string
  heatScore: number
  recommendedActions: string[]
}
export interface MisconceptionOverlayEdge {
  sourcePointId: number
  targetPointId: number
  relationLabel: string
}
export interface MisconceptionOverlayResponse {
  courseId?: number | null
  courseName: string
  days: number
  nodes: MisconceptionOverlayNode[]
  edges: MisconceptionOverlayEdge[]
  briefNotice: string
}

export interface CounterfactualChallengeResponse {
  challengeId: string
  anchorSubject: string
  anchorPredicate: string
  anchorObject: string
  scenarioPrompt: string
  guidingHint: string
}
export interface CounterfactualVerifyResponse {
  challengeId: string
  passed: boolean
  score: number
  feedback: string
  expectedMechanism: string
}

export interface PedagogyLabStat {
  labKey: string
  labLabel: string
  totalRuns: number
  passedRuns: number
  degradedRuns: number
  passRate: number
  avgScore: number
  avgDurationMs: number
}

export interface BlackBoxCasePublicView {
  caseId: string
  title: string
  difficulty: string
  specification: string
  inputFormatHint: string
  exampleInput: string
  validPartitionCount: number
  invalidPartitionCount: number
  boundaryTargetCount: number
  relatedConcepts: string[]
}
export interface BlackBoxCoverageItem {
  id: string
  category: string
  label: string
  covered: boolean
}
export interface BlackBoxEvaluationResult {
  caseId: string
  score: number
  passed: boolean
  validEpCoverage: number
  invalidEpCoverage: number
  onPointCoverage: number
  offPointCoverage: number
  inPointCoverage: number
  bvaCoverage: number
  submittedCount: number
  uniqueInputCount: number
  redundantCaseCount: number
  items: BlackBoxCoverageItem[]
  missedHints: string[]
  summaryFeedback: string
  relatedConcepts: string[]
}
export interface BlackBoxEvaluateResponse {
  evaluation: BlackBoxEvaluationResult
  graphAvailable: boolean
  groundedEvidence: string[]
  coachingNote: string
}

export interface SrsDefectTagOption {
  tagKey: string
  label: string
}
export interface SrsCasePublicView {
  caseId: string
  title: string
  difficulty: string
  rawRequirement: string
  contextNote: string
  tagOptions: SrsDefectTagOption[]
}
export interface SrsEvaluationResult {
  caseId: string
  score: number
  passed: boolean
  tagF1: number
  matchedTags: string[]
  missedTags: string[]
  wrongTags: string[]
  quantifiedMetricsFound: number
  hasTestableCondition: boolean
  remainingVagueTerms: string[]
  feedbackSummary: string
  referenceRewrite: string
  relatedConcepts: string[]
}
export interface SrsEvaluateResponse {
  evaluation: SrsEvaluationResult
  graphAvailable: boolean
  groundedEvidence: string[]
  coachingNote: string
}

export type ParsonsDifficulty = 'GUIDED' | 'STANDARD' | 'CHALLENGE'
export interface ParsonsStepBlock {
  stepId: string
  text: string
  locked: boolean
}
export interface ParsonsGenerateResponse {
  sessionId: string
  topic: string
  difficulty: string
  source: string
  graphAvailable: boolean
  promptInstruction: string
  blocks: ParsonsStepBlock[]
  expectedValidCount: number
  distractorCount: number
  academicNote: string
}
export interface ParsonsVerifyResult {
  score: number
  passed: boolean
  exactMatch: boolean
  kendallConsistency: number
  distractorExclusionRate: number
  inversionCount: number
  includedDistractors: string[]
  firstMisplacedStepLabel: string
  feedback: string
}
export interface ParsonsVerifyResponse {
  sessionId: string
  verification: ParsonsVerifyResult
  expectedOrderLabels: string[]
}

export type FullTextSearchDocType =
  | 'COURSE_SECTION'
  | 'MICRO_LESSON'
  | 'NOTE'
  | 'TUTOR_MESSAGE'
  | 'TEACHER_QA'

export interface HighlightSegment {
  text: string
  matched: boolean
}

export interface FullTextSearchHit {
  docId: string
  docType: FullTextSearchDocType | string
  docTypeLabel: string
  sourceId: number
  title: string
  snippet: string
  segments: HighlightSegment[]
  score: number
  courseId?: number | null
  sectionId?: number | null
  knowledgePointId?: number | null
  sessionId?: number | null
  updatedAt?: string
}

export interface FullTextSearchResponse {
  query: string
  engine: 'ELASTICSEARCH' | 'MYSQL_FALLBACK' | string
  total: number
  tookMs: number
  hits: FullTextSearchHit[]
}

export interface SearchIndexStatus {
  enabled: boolean
  healthy: boolean
  engine: 'ELASTICSEARCH' | 'MYSQL_FALLBACK' | string
  indexName: string
  analyzer: string
  clusterName: string
  esVersion: string
  documentCount: number
  message: string
  checkedAt: string
}

export interface ReindexResult {
  success: boolean
  engine: 'ELASTICSEARCH' | 'MYSQL_FALLBACK' | string
  indexName: string
  totalIndexed: number
  tookMs: number
  countsByType: Record<string, number>
  message: string
}

export interface CheckinDayItem {
  date: string
  source: 'MANUAL' | 'AUTO_STUDY' | string
  studyQualified: boolean
  qualifiedReason?: 'READING' | 'QUIZ' | 'REVIEW' | 'FLASHCARD' | string | null
  pointsEarned: number
}
export interface CheckinWeekDayItem {
  date: string
  label: string
  checkedIn: boolean
  studyQualified: boolean
  isToday: boolean
}
export interface CheckinBadgeItem {
  code: string
  name: string
  description: string
  unlocked: boolean
  unlockedAt?: string | null
  progressCurrent: number
  progressTarget: number
}
export interface CheckinNextBadge {
  code: string
  name: string
  progressCurrent: number
  progressTarget: number
}
export interface CheckinSummary {
  today: string
  month: string
  checkedInToday: boolean
  qualifiedToday: boolean
  qualifiedReason?: string | null
  todayPointsEarned: number
  totalPoints: number
  totalCheckinDays: number
  totalQualifiedDays: number
  currentStreak: number
  longestStreak: number
  streakAtRisk: boolean
  dailyTip: string
  days: CheckinDayItem[]
  weekDays: CheckinWeekDayItem[]
  badges: CheckinBadgeItem[]
  nextBadge?: CheckinNextBadge | null
}
export interface CheckinActionResult {
  alreadyCheckedIn: boolean
  pointsAwarded: number
  newlyUnlockedBadges: CheckinBadgeItem[]
  summary: CheckinSummary
}

