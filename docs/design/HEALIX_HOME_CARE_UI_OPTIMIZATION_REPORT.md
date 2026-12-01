# Healix C 端服务态首页 UI/UX 优化 · 总报告

> 日期：2026-12-01  
> 产品：Healix C 端 · 服务态（Care）首页  
> 状态：Step 1～3 均已完成并构建通过，待人工终验

---

## 1. 优化范围

在**不推翻现有设计、不改业务逻辑**的前提下，分三步优化服务态首页：

| Step | 内容 | 状态 |
|------|------|------|
| 1 | 健康目标 + 今日待办 | ✅ |
| 2 | 记录入口 + 健管师 + 连续打卡 + 健康档案 | ✅ |
| 3 | 顶部欢迎区 + 底部导航视觉 | ✅ |

设计原则：品牌绿、浅灰底、白卡、轻阴影；保留 3D 插画；避免过度装饰。

---

## 2. 修改文件清单

| 文件 | Step |
|------|------|
| `frontend-user/src/views/HomeView.vue` | 1 / 2 / 3 |
| `frontend-user/src/assets/icons/record/record-icons.svg` | 2（睡眠月牙；运动绿色跑步人形） |
| `frontend-user/src/assets/icons/health/exercise.svg` 等 | 运动图标同步（历史） |
| `frontend-user/src/App.vue` | 3（底栏视觉） |
| `frontend-user/src/shared/RecordIcon.vue` | sprite HMR 覆盖（辅助） |

分步报告：

- `docs/design/HEALIX_HOME_CARE_UI_OPTIMIZATION_STEP1.md`
- `docs/design/HEALIX_HOME_CARE_UI_OPTIMIZATION_STEP2.md`
- `docs/design/HEALIX_HOME_CARE_UI_OPTIMIZATION_STEP3.md`

---

## 3. 视觉优化摘要

### Step 1
- 核心目标：左品牌边线 + 浅底，进度 % 只出现一次；体重「当前 · 目标」与可安全计算的「距目标」。
- 每周运动去掉冗余侧栏 %。
- 待办：标题层级、括号拆分、数字单位 NBSP、完成态可读性、未完成优先排序（既有 UI 排序）。

### Step 2
- 记录入口统一 44px 画布与间距；运动/睡眠语义明确。
- 健管师 / 打卡 / 档案模块压缩，权重低于目标与待办。

### Step 3
- 欢迎区约压缩 10%，人物与问候区避挡。
- AI 底栏钮缩小、光晕减弱；选中品牌绿 / 未选中中性灰。
- 页底留白适配文档流底栏。

---

## 4. 业务逻辑

**全程未改**：目标进度算法、状态机、待办生成/完成判定、记录 API、路由与 Tab 结构。

---

## 5. 构建验证

```text
cd frontend-user && npx vite build
✓ built successfully（各 Step 均已跑通）
```

---

## 6. 截图索引

| 场景 | 路径 |
|------|------|
| Step1 final 375/390 | `docs/design/home-care-step1-tweak/final-*.png` |
| Step2 375/390 | `docs/design/home-care-step2/care-*.png` |
| Step3 首屏 375/390 | `docs/design/home-care-step3/care-*-top.png` |

建议人工再测：**320 / 375 / 390 / 430** 宽度，以及沟通未读角标、各记录入口跳转。

---

## 7. 遗留

1. 部分演示账号今日待办为空，带单位换行 / 完成态需有任务账号复核。  
2. Free 首页未纳入本轮改造（仅确保 Care 改动不破坏 Free）。  
3. 底栏在 `App.vue`，全局生效；若 Free 视觉需单独微调可另开任务。

---

## 8. 结论

服务态首页三步 UI/UX 优化已按计划落地，可进行终验。
