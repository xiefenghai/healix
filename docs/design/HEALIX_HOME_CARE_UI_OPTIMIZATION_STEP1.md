# Healix C 端服务态首页 UI/UX 优化 · Step 1 最终报告

> 日期：2026-12-01  
> 范围：**仅 Step 1**（健康目标 + 今日待办）  
> 状态：**最终验收微调完成**，暂停；**未启动 Step 2 / Step 3**

---

## 1. 修改范围

| 文件 | 改动 |
|------|------|
| `frontend-user/src/views/HomeView.vue` | 仅 Care 态今日待办展示层标题处理与完成态 CSS |

**未修改**：API、任务生成/完成判定、目标进度算法（`realGoalPct` / `healthGauge.pct`）、Free 首页、其他页面。

---

## 2. 最终验收微调

### 2.1 待办标题数字与单位

- 新增展示层 `softenTodoDisplayText`：在 **ml / kg / 分钟 / mmHg** 等单位前使用 NBSP，避免「2700」与「ml」拆行。
- 保留 `splitTodoTitle` 括号拆分；不改任务原始 `title` 字段。
- 例：`足量饮水，每日约 2700 ml` → 展示仍用原标题语义，但 `2700 ml` 粘连换行。

### 2.2 已完成任务视觉

- 去掉整行过低 `opacity`。
- 标题删除线保留，颜色加深至 `#64748b`；辅助文案 `#94a3b8`。
- 图标略降透明度（约 0.72），绿色完成勾选与浅绿「已完成」标签保持清晰。
- 整体仍弱于未完成任务。

### 2.3 待办排序

- **未改排序逻辑。** 现有 `sortedTasks` 已是 UI 层「未完成优先、已完成靠后」（庆祝弹跳动效期间临时置顶除外），属既有安全展示排序，无额外业务强制顺序。

### 2.4 健康目标

- 进度百分比继续只读 `healthGauge.pct`（经 `realGoalPct`），UI **不重算**。
- 体重文案 / 「距目标」/ 每周运动去重百分比：保持二次微调结果。

---

## 3. 构建

```text
cd frontend-user && npx vite build
✓ built in ~1.05s
```

---

## 4. 截图

| 说明 | 路径 |
|------|------|
| 最终 375 | `docs/design/home-care-step1-tweak/final-375.png` |
| 最终 390 | `docs/design/home-care-step1-tweak/final-390.png` |

当前演示账号今日待办为空；带单位换行与已完成态请用有任务账号核对。

---

## 5. Step 1 结论

Step 1（健康目标层级 + 今日待办信息层级与完可读性）**正式结束**。  
确认通过后再启动 Step 2。
