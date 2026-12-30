/**
 * 零组冷启 · 六项能力目录与本地演示数据。
 * 全部为虚构样例，仅用于产品功能体验，不写入档案、不触发真实业务。
 */

export type ZeroTeamCapabilityKey =
  | 'archive'
  | 'assess-parse'
  | 'plan-gen'
  | 'followup'
  | 'report-ocr'
  | 'portrait'

export type ZeroTeamCapability = {
  key: ZeroTeamCapabilityKey
  step: number
  title: string
  desc: string
  detail: string
  icon: string
  subtitle: string
  valueLine: string
  process: string[]
  collab: string
}

/** 固定顺序 1~6。环绕位置：左为建档、评估、方案，右为随访、画像、报告。 */
export const zeroTeamCapsLeftKeys: ZeroTeamCapabilityKey[] = ['archive', 'assess-parse', 'plan-gen']
export const zeroTeamCapsRightKeys: ZeroTeamCapabilityKey[] = ['followup', 'portrait', 'report-ocr']


export const zeroTeamCapabilities: ZeroTeamCapability[] = [
  {
    key: 'archive',
    step: 1,
    icon: '/images/capsule-icons/01-quick-profile.png',
    title: '智能建档与资料整理',
    desc: '患者信息整理，快速建立健康档案。',
    detail: '从面谈记录和患者资料中提取信息，整理成待确认档案。',
    subtitle: '健管智能体整理面谈资料，并把整理结果更新到患者档案。',
    valueLine: '健管智能体整理面谈资料，并把整理结果更新到患者档案。',
    process: ['接收资料', 'AI 提取', '更新档案', '人工确认'],
    collab: '健管智能体负责整理并写入待确认档案，健管师核实后纳入正式档案。',
  },
  {
    key: 'assess-parse',
    step: 2,
    icon: '/images/capsule-icons/02-smart-assessment.png',
    title: 'AI 辅助健康评估',
    desc: '信息自动归集，提炼评估摘要。',
    detail: '汇总健康资料并标出重点关注因素，评估结论由健管师审核。',
    subtitle: '先按资料录入首诊问卷，再生成评估总结，供健管师审核。',
    valueLine: '先按资料录入首诊问卷，再生成评估总结，供健管师审核。',
    process: ['汇总资料', '问卷录入', '评估摘要', '人工确认'],
    collab: 'AI 辅助整理评估信息，专业判断由健管师完成。',
  },
  {
    key: 'plan-gen',
    step: 3,
    icon: '/images/capsule-icons/04-personalized-plan.png',
    title: '健康管理方案生成',
    desc: '结合健康画像，协助制定个性化方案。',
    detail: '根据评估结果起草方案文档，发布前须健管师审核。',
    subtitle: 'AI 结合患者健康资料和评估结果，协助健管师制定个性化健康管理方案。',
    valueLine: 'AI 结合患者健康资料和评估结果，协助健管师制定个性化健康管理方案。',
    process: ['整合资料', 'AI 起草', '方案草稿', '人工确认'],
    collab: 'AI 协助起草，健管师负责审核、修订和最终确认。',
  },
  {
    key: 'followup',
    step: 4,
    icon: '/images/capsule-icons/05-followup-alert.png',
    title: '随访提醒与异常预警',
    desc: '跟踪执行情况，及时提醒风险。',
    detail: '整理待办与需跟进事项，是否联系患者由健管师决定。',
    subtitle: 'AI 帮助健管师整理待办任务，及时发现需要跟进的患者。',
    valueLine: 'AI 帮助健管师整理待办任务，及时发现需要跟进的患者。',
    process: ['汇总计划', 'AI 识别', '整理待办', '人工确认'],
    collab: 'AI 负责提醒和整理，健管师负责专业判断和干预。',
  },
  {
    key: 'report-ocr',
    step: 5,
    icon: '/images/capsule-icons/03-report-ocr.png',
    title: '报告识别与指标提取',
    desc: '拍照或文字识别，自动提取健康指标。',
    detail: '从检验报告提取结构化指标，对照参考范围后由健管师核实。',
    subtitle: '上传检查报告，AI 自动识别健康指标，快速提取结构化数据。',
    valueLine: '上传检查报告，AI 自动识别健康指标，快速提取结构化数据。',
    process: ['导入报告', 'AI 识别', '提取指标', '人工确认'],
    collab: '展示识别和提取结果，由健管师核实，不作疾病诊断。',
  },
  {
    key: 'portrait',
    step: 6,
    icon: '/images/capsule-icons/06-dynamic-profile.png',
    title: '患者动态画像与总结',
    desc: '汇总健康变化，生成动态总结。',
    detail: '按时间顺序汇总指标与执行情况，阶段结论由健管师确认。',
    subtitle: 'AI 持续汇总患者健康变化和方案执行情况，帮助健管师掌握管理进展。',
    valueLine: 'AI 持续汇总患者健康变化和方案执行情况，帮助健管师掌握管理进展。',
    process: ['汇总数据', 'AI 分析', '整理近况', '人工确认'],
    collab: '帮助健管师快速了解患者近况，沟通仍由健管师完成。',
  },
]

export type ProfileDemoMode = 'portrait' | 'summary'

export type ServiceFlowStage = {
  title: string
  aiTag: string
  icon: 'archive' | 'assess' | 'plan' | 'followup' | 'summary' | 'report'
  cap: ZeroTeamCapabilityKey
  profileMode?: ProfileDemoMode
}

/** 标准健康管理服务流程六阶段，与右上演示能力共用同一套选中状态。 */
export const serviceFlowStages: ServiceFlowStage[] = [
  { title: '建档和分组', aiTag: 'AI 智能建档', icon: 'archive', cap: 'archive' },
  { title: '健康评估', aiTag: 'AI 多维评估', icon: 'assess', cap: 'assess-parse' },
  { title: '制定管理方案', aiTag: 'AI 定制方案', icon: 'plan', cap: 'plan-gen' },
  { title: '定期随访', aiTag: 'AI 异常预警', icon: 'followup', cap: 'followup' },
  { title: '定期报告', aiTag: 'AI 指标汇总', icon: 'report', cap: 'portrait', profileMode: 'summary' },
  { title: '阶段总结', aiTag: 'AI 阶段画像', icon: 'summary', cap: 'portrait', profileMode: 'portrait' },
]

/** 由当前演示能力反查所属服务阶段；报告识别归入评估。 */
export function serviceFlowIndexOf(cap: ZeroTeamCapabilityKey | null, profileMode: ProfileDemoMode) {
  if (!cap) return -1
  if (cap === 'report-ocr') return 1
  return serviceFlowStages.findIndex(
    (s) => s.cap === cap && (!s.profileMode || s.profileMode === profileMode),
  )
}

export const DEMO_DISCLAIMER = '示例数据，仅用于产品功能体验，不会写入真实档案。'

export const archiveDemo = {
  fileName: '患者初次面谈记录.txt',
  notes: [
    '女性，45岁',
    '有高血压病史',
    '平时运动较少',
    '希望改善体重和血压管理',
    '过敏史尚未确认',
  ],
  extracted: [
    { label: '基本信息', value: '张女士，45岁' },
    { label: '健康情况', value: '高血压病史' },
    { label: '生活习惯', value: '运动较少' },
    { label: '健康诉求', value: '体重管理、血压管理' },
    { label: '过敏史', value: '待补充' },
  ],
  mapping: [
    { source: '女性，45岁', field: '基本信息', value: '张女士，45岁' },
    { source: '有高血压病史', field: '健康情况', value: '高血压病史' },
    { source: '平时运动较少', field: '生活习惯', value: '运动较少' },
    { source: '希望改善体重和血压管理', field: '健康诉求', value: '体重管理、血压管理' },
    { source: '过敏史尚未确认', field: '过敏史', value: '待补充' },
  ],
  extractedCount: 5,
  pendingCount: 1,
  source: '患者初次面谈记录',
  missing: '过敏史、近期血压记录、用药情况',
}

export const assessmentDemo = {
  patient: '张女士',
  age: '45岁',
  sources: '患者档案、首诊问卷、健康指标',
  recognized: [
    { label: '在家有测血压吗？', value: '基本不测', pending: false },
    { label: '最近的高压大概多少？', value: '132', pending: false },
    { label: '平时运动情况？', value: '较少', pending: false },
    { label: '过敏史？', value: '待确认', pending: true },
  ],
  quiz: {
    completeness: 46,
    saveText: '识别结果已填入',
    moduleTitle: '高血压管理',
    progress: '本模块进度 1/7',
    script: '血压这边我想再确认几件事。在家测不测血压？最近一次高压、低压大概多少？',
    modules: [
      { title: '高血压管理', tone: 'miss' as const, on: true },
      { title: '运动行为', tone: 'ok' as const, on: false },
      { title: '诉求与目标', tone: 'ok' as const, on: false },
      { title: '过敏与忌口', tone: 'pending' as const, on: false },
    ],
    questions: [
      {
        label: '在家有测血压吗？',
        required: true,
        type: 'enum' as const,
        options: ['有在家测', '基本不测', '偶尔测', '不清楚'],
        selected: '基本不测',
        pending: false,
      },
      {
        label: '最近的高压大概多少？',
        required: true,
        type: 'number' as const,
        unit: 'mmHg',
        value: '132',
        pending: false,
      },
      {
        label: '平时运动情况？',
        required: true,
        type: 'enum' as const,
        options: ['规律运动', '较少', '几乎不运动'],
        selected: '较少',
        pending: false,
      },
      {
        label: '过敏史？',
        required: false,
        type: 'enum' as const,
        options: ['无', '有', '待确认'],
        selected: '待确认',
        pending: true,
      },
    ],
  },
  aiSummary: {
    source: '来源：AI',
    overview: '张女士，45岁。有高血压病史，运动较少，希望改善体重和血压管理。',
    keyPoints: [
      '在家基本不测血压，近期高压约 132 mmHg',
      '运动较少，诉求为体重和血压管理',
    ],
    risks: [
      '过敏史待确认，方案前需核对',
      '近期血压记录不完整',
    ],
    nextActions: [
      '补录近期血压记录',
      '核对过敏史后由健管师审核',
    ],
  },
  summary:
    '张女士，45岁。已整理血压记录、运动情况和过敏史等待核项，供健管师审核。',
}

export const planDemo = {
  title: '张女士 · 综合健康管理方案',
  period: '12周',
  version: 'V1',
  stageGoal: '12 周内建立连续记录，并由健管师每 4 周复盘调整。',
  stats: [
    { label: '健康目标', value: '3项' },
    { label: '干预措施', value: '8项' },
    { label: '管理周期', value: '12周' },
  ],
  modules: [
    {
      title: '健康目标',
      items: [
        { label: '阶段管理目标', value: '建立血压与体重的连续观察，逐步形成可执行的日常安排。' },
        { label: '目标指标', value: '家庭血压记录完整率、体重变化趋势、每周运动完成情况。' },
        { label: '评估周期', value: '每 4 周由健管师复盘一次。' },
      ],
    },
    {
      title: '运动计划',
      items: [
        { label: '运动类型', value: '快走为主，逐步加入轻松拉伸。' },
        { label: '运动频率', value: '每周 3 次，每次约 30 分钟。' },
        { label: '执行建议', value: '以能交谈的强度起步，身体不适时暂停并告知健管师。' },
      ],
    },
    {
      title: '饮食计划',
      items: [
        { label: '饮食结构', value: '三餐定时，增加蔬菜，减少过咸加工食品。' },
        { label: '营养建议', value: '关注烹调用盐与含糖饮料，结合过敏史补充后再细化。' },
        { label: '日常安排', value: '工作日准备简易加餐，周末复盘一周饮食记录。' },
      ],
    },
    {
      title: '执行计划',
      items: [
        { label: '阶段任务', value: '第 1–4 周建立记录习惯，第 5–8 周稳定执行，第 9–12 周复盘调整。' },
        { label: '打卡安排', value: '血压记录、运动完成、饮食自评。' },
        { label: '随访计划', value: '每 2 周一次随访沟通，由健管师确认是否需要调整。' },
      ],
    },
  ],
  reviseHint: '将运动频率调整为每周 4 次快走，并补充过敏史确认后再细化饮食建议。',
  revisedExercise: '每周 4 次，每次约 30 分钟快走。',
}

export const followupDemo = {
  stats: [
    { label: '今日待办', value: '8项' },
    { label: '已完成', value: '5项' },
    { label: '重点关注', value: '2项' },
  ],
  tasks: [
    {
      id: 't1',
      name: '张女士',
      title: '今日随访',
      content: '需要了解近期血压记录及方案执行情况。',
      priority: '优先处理',
      tone: 'warn' as const,
      source: '方案执行提醒 · 演示任务',
      detail: '该任务用于展示今日随访如何被整理出来，便于健管师安排沟通顺序。',
      action: '核对近期血压记录，询问方案执行中的困难，记录沟通要点。',
      script: '您好，我是您的健管师。想了解一下这几天的血压记录，以及方案执行时有没有不方便的地方。',
    },
    {
      id: 't2',
      name: '李先生',
      title: '方案执行跟进',
      content: '本周运动任务完成情况需要确认。',
      priority: '待跟进',
      tone: 'info' as const,
      source: '方案打卡汇总 · 演示任务',
      detail: '本周运动任务尚未完成确认，适合纳入今日跟进列表。',
      action: '查看本周运动打卡，确认未完成原因后再决定是否调整安排。',
      script: '您好，想和您确认一下这周的运动安排完成得怎么样，有没有需要我们一起调整的地方。',
    },
    {
      id: 't3',
      name: '王女士',
      title: '指标异常提醒',
      content: '示例记录出现异常变化，建议核对数据并联系患者。',
      priority: '待核实',
      tone: 'danger' as const,
      source: '指标变化提示 · 演示任务',
      detail: '演示记录中出现与既往不同的读数。需先核对测量时间、设备和记录完整性，再决定是否联系。',
      action: '先核对原始记录是否完整、是否录错，再由健管师决定是否联系患者。',
      script: '您好，我们看到一条近期记录和之前不太一样，想先和您核对一下当时的测量情况。',
    },
  ],
}

export const reportDemo = {
  fileName: '血液检验报告.jpg',
  hospital: '示例检验中心（虚构）',
  sample: '静脉血',
  patient: '张女士',
  text: '张女士，静脉血。糖化血红蛋白 7.4%，空腹血糖 7.8 mmol/L，LDL-C 3.6 mmol/L，血肌酐 72 μmol/L。',
  disclaimer: '虚构数据，仅用于演示识别流程。',
  statuses: ['识别完成', '待健管师核实', '参考范围内'],
  metrics: [
    {
      key: 'hba1c',
      name: '糖化血红蛋白',
      value: '7.4%',
      range: '4.0–6.0%',
      status: '超出参考范围',
      tone: 'warn' as const,
      region: '报告中部第 1 行',
      note: '结果高于本演示采用的参考范围 4.0–6.0%，需健管师对照原报告核实。',
    },
    {
      key: 'fpg',
      name: '空腹血糖',
      value: '7.8 mmol/L',
      range: '3.9–6.1 mmol/L',
      status: '超出参考范围',
      tone: 'warn' as const,
      region: '报告中部第 2 行',
      note: '结果高于本演示采用的参考范围 3.9–6.1 mmol/L，需健管师对照原报告核实。',
    },
    {
      key: 'ldl',
      name: 'LDL-C',
      value: '3.6 mmol/L',
      range: '< 3.4 mmol/L',
      status: '略高于参考上限',
      tone: 'warn' as const,
      region: '报告中部第 3 行',
      note: '结果略高于本演示采用的参考上限 3.4 mmol/L，需健管师结合完整报告核实。',
    },
    {
      key: 'cr',
      name: '血肌酐',
      value: '72 μmol/L',
      range: '41–81 μmol/L',
      status: '参考范围内',
      tone: 'ok' as const,
      region: '报告中部第 4 行',
      note: '结果落在本演示采用的参考范围 41–81 μmol/L 内。',
    },
  ],
}

export const profileDemo = {
  patient: '张女士',
  stage: '健康管理第4周',
  portrait: {
    inputNote: '汇总档案、评估关注点和近期执行记录。',
    rows: [
      { label: '基本信息', value: '张女士，45岁' },
      { label: '健康情况', value: '高血压病史' },
      { label: '健康诉求', value: '体重、血压管理' },
      { label: '当前焦点', value: '饮食执行待跟进' },
    ],
  },
  weight: {
    label: '体重',
    value: '68.5kg',
    hint: '较起始记录下降1.5kg',
    categories: ['第0周', '第1周', '第2周', '第3周', '第4周'],
    series: [70.0, 69.6, 69.2, 68.8, 68.5],
  },
  bp: {
    label: '血压',
    value: '132/84mmHg',
    hint: '最近一次记录',
    categories: ['第1周', '第2周', '第3周', '第4周'],
    seriesSys: [138, 136, 134, 132],
    seriesDia: [88, 86, 85, 84],
  },
  completion: 78,
  summary:
    '近期体重记录较初始值下降，部分运动任务已完成。建议健管师继续关注饮食执行情况，并与患者沟通后续目标。',
  fullSummary:
    '第 0 周至第 4 周的演示记录显示，体重由 70.0kg 变化至 68.5kg；最近一次血压记录为 132/84mmHg。本阶段任务完成率 78%。以上均为按时间顺序排列的历史记录汇总，用于帮助健管师复盘，不代表实时测量。',
  nextStep: '待健管师确认',
}
