# Healix C 端服务态首页 UI/UX 优化 · Step 3 报告

> 日期：2026-12-01  
> 范围：**仅 Step 3**（顶部欢迎区 + 底部导航视觉）  
> 状态：已完成构建与截图；三步优化可收口验收

---

## 1. 修改文件

| 文件 | 改动 |
|------|------|
| `frontend-user/src/views/HomeView.vue` | Care 欢迎区高度/人物/问候区约压缩 10%；页底滚动留白适配文档流底栏 |
| `frontend-user/src/App.vue` | 底栏阴影与未选中色收敛；AI 中间钮缩小并减弱光晕 |

**未修改**：路由、Tab 顺序、未读角标逻辑、插画资源、业务 API。

---

## 2. 视觉变化

### 2.1 欢迎区（Care）
- `min-height` 172→154；问候行高 118→106；人物约 138→124。
- 问候文字 `max-width` 略增，降低人物遮挡风险。
- 保留原 3D 插画与问候/就诊人切换。

### 2.2 底部导航
- AI 钮 48→42，上浮 -14→-10；光晕环减弱。
- 未选中色改为中性 `#94a3b8`；选中仍为品牌绿。
- 保留沟通未读 badge；不改 Tab 结构。
- Care 页内底距收敛（底栏已在 flex 文档流中）。

---

## 3. 业务逻辑

**否。**

---

## 4. 构建

```text
cd frontend-user && npx vite build
✓ built in ~4.5s
```

---

## 5. 截图

| 说明 | 路径 |
|------|------|
| 375 首屏 | `docs/design/home-care-step3/care-375-top.png` |
| 390 首屏 | `docs/design/home-care-step3/care-390-top.png` |

---

## 6. 下一步

Step 1～3 均已落地。总报告见 `HEALIX_HOME_CARE_UI_OPTIMIZATION_REPORT.md`。
