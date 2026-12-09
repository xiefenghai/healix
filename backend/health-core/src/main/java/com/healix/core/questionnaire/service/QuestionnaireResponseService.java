package com.healix.core.questionnaire.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.allergy.dto.AllergyItemDto;
import com.healix.core.allergy.dto.AllergySummaryDto;
import com.healix.core.allergy.enums.AllergyCategoryEnum;
import com.healix.core.allergy.enums.AllergyStatusEnum;
import com.healix.core.allergy.service.AllergyService;
import com.healix.core.allergy.service.AllergyService.AllergyCommand;
import com.healix.core.allergy.support.AllergenCatalog;
import com.healix.core.careplan.support.CarePlanPromptContextSupport;
import com.healix.core.consent.domain.PeopleConsent;
import com.healix.core.consent.mapper.PeopleConsentMapper;
import com.healix.core.field.ArchiveFields;
import com.healix.core.field.FieldCatalog;
import com.healix.core.field.FieldDef;
import com.healix.core.field.FieldStore;
import com.healix.core.field.FieldValue;
import com.healix.core.field.FieldWriteSource;
import com.healix.core.field.PeopleFieldService;
import com.healix.core.field.SensitiveFieldMask;
import com.healix.core.goal.domain.PeopleHealthGoal;
import com.healix.core.goal.mapper.PeopleHealthGoalMapper;
import com.healix.core.medication.dto.MedicationViewDto;
import com.healix.core.medication.enums.MedicationSourceEnum;
import com.healix.core.medication.enums.MedicationStatusEnum;
import com.healix.core.medication.service.MedicationService;
import com.healix.core.medication.service.MedicationService.MedicationCommand;
import com.healix.core.identity.domain.StaffProfile;
import com.healix.core.identity.mapper.StaffProfileMapper;
import com.healix.core.people.domain.PeopleProfile;
import com.healix.core.people.mapper.PeopleProfileMapper;
import com.healix.core.program.domain.PeopleProgramEnrollment;
import com.healix.core.program.service.ProgramEnrollmentService;
import com.healix.core.questionnaire.HighlightRule;
import com.healix.core.questionnaire.IntakeDepth;
import com.healix.core.questionnaire.ModuleDef;
import com.healix.core.questionnaire.ModuleItem;
import com.healix.core.questionnaire.PatientCFastFields;
import com.healix.core.questionnaire.PatientCQuickFields;
import com.healix.core.questionnaire.QuestionnaireCatalog;
import com.healix.core.questionnaire.QuestionnaireDef;
import com.healix.core.questionnaire.ShowIf;
import com.healix.core.questionnaire.domain.QuestionnaireResponse;
import com.healix.core.questionnaire.dto.IntakeStatusView;
import com.healix.core.questionnaire.dto.QuestionnaireResponseView;
import com.healix.core.questionnaire.mapper.QuestionnaireResponseMapper;
import com.healix.core.vitals.domain.VitalRecord;
import com.healix.core.vitals.enums.VitalSourceEnum;
import com.healix.core.vitals.mapper.VitalRecordMapper;
import com.healix.core.vitals.service.VitalService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 问卷作答：打开预填、草稿保存、提交写回。草稿不写元数据；提交走 {@link PeopleFieldService}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionnaireResponseService {

    public static final String PURPOSE_INTAKE = "INTAKE";
    public static final String PURPOSE_SUPPLEMENT = "SUPPLEMENT";
    public static final String PURPOSE_ASSESSMENT = "ASSESSMENT";
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_SUBMITTED = "SUBMITTED";
    private static final String Q_WL_INTAKE = "WL_INTAKE";

    private final QuestionnaireCatalog catalog;
    private final FieldCatalog fieldCatalog;
    private final QuestionnaireResponseMapper responseMapper;
    private final PeopleFieldService peopleFieldService;
    private final PeopleProfileMapper peopleProfileMapper;
    private final VitalRecordMapper vitalRecordMapper;
    private final VitalService vitalService;
    private final ProgramEnrollmentService enrollmentService;
    private final PeopleHealthGoalMapper goalMapper;
    private final PeopleConsentMapper consentMapper;
    private final MedicationService medicationService;
    private final AllergyService allergyService;
    private final StaffProfileMapper staffProfileMapper;

    /** 重发链接：保留当前草稿/上版答案给患者核对 */
    public static final String RELINK_KEEP = "KEEP";
    /** 重发链接：清空作答（仅换人/全填错） */
    public static final String RELINK_CLEAR = "CLEAR";

    /** 患者已初步交卷，待健管师沟通确认 */
    public static final String CONFIRM_AWAITING_STAFF = "AWAITING_STAFF";
    /** 健管师已确认并正式提交评估 */
    public static final String CONFIRM_STAFF_CONFIRMED = "STAFF_CONFIRMED";

    private static final String FIELD_MEDICATION_CURRENT = "medication.current";
    private static final String FIELD_ALLERGY_STATUS = "allergy.status";
    private static final String FIELD_ALLERGY_FOOD = "allergy.food";
    private static final String FIELD_ALLERGY_DRUG = "allergy.drug";
    private static final String FIELD_ALLERGY_FOOD_TAGS = "allergy.foodTags";
    private static final String FIELD_ALLERGY_DRUG_TAGS = "allergy.drugTags";
    /** C 端「其他」手填，随 Tags 一并写入过敏档案 */
    private static final String FIELD_ALLERGY_FOOD_OTHER_NOTE = "allergy.foodOtherNote";
    private static final String FIELD_ALLERGY_DRUG_OTHER_NOTE = "allergy.drugOtherNote";

    public QuestionnaireResponseView get(String id) {
        QuestionnaireResponse row = require(id);
        return toView(row, true);
    }

    /**
     * 客户页首诊状态：已提交后相对最新问卷版本，统计元数据仍为空的题（待补）。
     */
    public IntakeStatusView intakeStatus(String tenantId, String peopleId) {
        QuestionnaireDef latest = catalog.latest(Q_WL_INTAKE);
        QuestionnaireResponse submitted =
                responseMapper.findLatestSubmitted(tenantId, peopleId, PURPOSE_INTAKE);
        if (submitted == null) {
            // 补填提交也算「已做过首诊」
            submitted = responseMapper.findLatestSubmitted(tenantId, peopleId, PURPOSE_SUPPLEMENT);
        }
        IntakeStatusView view = new IntakeStatusView();
        view.setQuestionnaireCode(latest.code());
        view.setLatestVersion(latest.version());
        view.setHasSubmitted(submitted != null);
        QuestionnaireResponse awaiting = findAwaitingStaffConfirmSubmit(tenantId, peopleId);
        if (awaiting != null) {
            view.setAwaitingStaffConfirm(true);
            view.setAwaitingConfirmResponseId(awaiting.getId());
        }
        if (submitted != null) {
            view.setSubmittedVersion(submitted.getQuestionnaireVersion());
            view.setLatestSubmittedId(submitted.getId());
            if (submitted.getSubmittedAt() != null) {
                view.setSubmittedAt(submitted.getSubmittedAt().toString());
            }
            IntakeDepth depth = IntakeDepth.fromCompletenessJson(submitted.getCompletenessJson());
            view.setSubmittedDepth(depth.name());
            view.setSubmittedDepthLabel(depth.label());
            fillIntakeCompletenessCounts(view, submitted.getCompletenessJson());
        } else {
            // 未提交：用进行中草稿的完整度，避免驾驶舱空白
            QuestionnaireResponse draft =
                    responseMapper.findDraft(tenantId, peopleId, PURPOSE_INTAKE, null, null);
            if (draft != null) {
                fillIntakeCompletenessCounts(view, draft.getCompletenessJson());
            }
        }
        if (submitted == null) {
            return view;
        }
        List<IntakeStatusView.PendingField> pending = computePendingFields(tenantId, peopleId, latest);
        view.setPendingFields(pending);
        view.setPendingCount(pending.size());
        return view;
    }

    /** 从 completenessJson 抽出 allDone/allTotal，供驾驶舱「首诊评估完成度」展示。 */
    private static void fillIntakeCompletenessCounts(IntakeStatusView view, String completenessJson) {
        if (view == null || completenessJson == null || completenessJson.isBlank()) {
            return;
        }
        try {
            JsonNode n = JsonUtils.readTree(completenessJson);
            if (n == null || !n.isObject()) {
                return;
            }
            int done = n.path("allDone").asInt(-1);
            int total = n.path("allTotal").asInt(-1);
            if (done < 0 || total <= 0) {
                return;
            }
            view.setFilledCount(done);
            view.setTotalCount(total);
            view.setCompletenessPercent((int) Math.round(100.0d * done / total));
        } catch (Exception ignored) {
            // 焦点面板不因完整度解析失败中断
        }
    }

    /**
     * 打开 / 续开首诊草稿。
     *
     * @param programCode {@code WEIGHT_LOSS} / {@code DIABETES} / {@code HYPERTENSION} / {@code NONE}；
     *     空则沿用草稿；新建草稿不默认减重，需健管师勾选管理方向
     */
    @Transactional
    public QuestionnaireResponseView openIntake(
            String tenantId,
            String orgId,
            String peopleId,
            String staffId,
            String followupRecordId,
            String programCode,
            String channel) {
        QuestionnaireDef q = catalog.latest(Q_WL_INTAKE);
        QuestionnaireResponse draft =
                responseMapper.findDraft(tenantId, peopleId, PURPOSE_INTAKE, followupRecordId, null);
        if (draft != null) {
            if (programCode != null && !programCode.isBlank()) {
                draft.setProgramCode(programCode);
                applyEnrollment(draft, tenantId, orgId, peopleId, staffId);
            }
            if (channel != null && !channel.isBlank()) {
                draft.setChannel(channel);
            }
            // 空草稿：按「上次答卷 + 最近档案/指标」刷新预填，并升到最新问卷版本
            if (answersBlank(asObject(draft.getAnswersJson()))) {
                ObjectNode prefill = buildPrefill(tenantId, peopleId, q);
                draft.setQuestionnaireCode(q.code());
                draft.setQuestionnaireVersion(q.version());
                draft.setPrefillJson(JsonUtils.toJson(prefill));
                draft.setCompletenessJson(
                        JsonUtils.toJson(
                                completeness(
                                        q,
                                        JsonUtils.emptyObject(),
                                        answersLookup(JsonUtils.emptyObject()),
                                        null)));
            }
            seedStaffConfirmDraftIfNeeded(draft, tenantId, peopleId, staffId, q);
            EntityMeta.onUpdate(draft);
            responseMapper.updateDraft(draft);
            return toView(draft, true);
        }

        String prog = programCode == null || programCode.isBlank() ? ProgramEnrollmentService.NONE : programCode;
        ObjectNode prefill = buildPrefill(tenantId, peopleId, q);
        QuestionnaireResponse row = new QuestionnaireResponse();
        row.setTenantId(tenantId);
        row.setOrgId(orgId);
        row.setPeopleId(peopleId);
        row.setQuestionnaireCode(q.code());
        row.setQuestionnaireVersion(q.version());
        row.setPurpose(PURPOSE_INTAKE);
        row.setFollowupRecordId(followupRecordId);
        row.setStatus(STATUS_DRAFT);
        row.setChannel(channel);
        row.setProgramCode(prog);
        row.setPrefillJson(JsonUtils.toJson(prefill));
        row.setAnswersJson("{}");
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        row.setCompletenessJson(JsonUtils.toJson(completeness(q, JsonUtils.emptyObject(), answersLookup(JsonUtils.emptyObject()), null)));
        applyEnrollment(row, tenantId, orgId, peopleId, staffId);
        seedStaffConfirmDraftIfNeeded(row, tenantId, peopleId, staffId, q);
        EntityMeta.onCreate(row);
        responseMapper.insert(row);
        return toView(row, true);
    }

    /**
     * B 端重发填写链接前准备草稿。
     *
     * <p>{@link #RELINK_KEEP}：保留当前草稿或上版已提交答案，并标注健管师相对患者上版改动的字段；
     * {@link #RELINK_CLEAR}：清空作答，仅保留档案类预填。
     */
    @Transactional
    public void preparePatientRelinkDraft(
            String tenantId, String orgId, String peopleId, String staffId, String prefillMode) {
        String mode = StringUtils.hasText(prefillMode) ? prefillMode.trim().toUpperCase(Locale.ROOT) : RELINK_KEEP;
        if (RELINK_CLEAR.equals(mode)) {
            clearPatientRelinkDraft(tenantId, orgId, peopleId, staffId);
            return;
        }
        QuestionnaireResponseView opened =
                openIntake(tenantId, orgId, peopleId, staffId, null, null, "B_WORKSPACE");
        QuestionnaireResponse row = require(opened.getId());
        // 刷新预填元数据，但保留健管师已改的答案
        QuestionnaireDef q =
                catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode answers = asObject(row.getAnswersJson());
        ObjectNode freshPrefill = buildPrefill(tenantId, peopleId, q, true);
        // 答案里已有的值写回预填 value，便于 C 端展示溯源/建议修改
        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (ArchiveFields.isEmpty(e.getValue())) {
                continue;
            }
            ObjectNode cell = freshPrefill.has(e.getKey()) && freshPrefill.get(e.getKey()).isObject()
                    ? (ObjectNode) freshPrefill.get(e.getKey())
                    : JsonUtils.emptyObject();
            cell.set("value", e.getValue());
            freshPrefill.set(e.getKey(), cell);
        }
        row.setPrefillJson(JsonUtils.toJson(freshPrefill));
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        row.setChannel("B_WORKSPACE");
        annotateStaffReviewHints(row, staffId);
        EntityMeta.onUpdate(row);
        responseMapper.updateDraft(row);
    }

    /**
     * C 端打开 / 续开首诊草稿；按 {@link IntakeDepth} 过滤可见题（不含 STAFF）。
     */
    @Transactional
    public QuestionnaireResponseView openPatientIntake(
            String tenantId, String orgId, String peopleId, String accountId, IntakeDepth depth) {
        IntakeDepth d = depth == null ? IntakeDepth.MINIMAL : depth;
        QuestionnaireResponseView view =
                openIntake(tenantId, orgId, peopleId, accountId, null, null, "C_APP");
        QuestionnaireResponse row = require(view.getId());
        // 把建档预填铺进答案；姓名等已有值不再出题；授权方式由同意题代填
        ObjectNode seeded =
                mergePrefillValues(asObject(row.getPrefillJson()), asObject(row.getAnswersJson()));
        ensureCareTracksFromAppeal(seeded);
        ensurePatientConsentMethod(seeded);
        row.setAnswersJson(JsonUtils.toJson(seeded));
        // 相对患者上版差异 → staffSuggested（健管师改过的题）
        String hintStaffId = row.getFilledById();
        row.setFilledByType("PATIENT");
        row.setFilledById(accountId);
        row.setChannel("C_APP");
        annotateStaffReviewHints(row, hintStaffId);
        ObjectNode complete = asObject(row.getCompletenessJson());
        complete.put("depth", d.name());
        complete.put("depthLabel", d.label());
        row.setCompletenessJson(JsonUtils.toJson(complete));
        EntityMeta.onUpdate(row);
        responseMapper.updateDraft(row);
        return toPatientView(require(row.getId()), d);
    }

    private void clearPatientRelinkDraft(String tenantId, String orgId, String peopleId, String staffId) {
        QuestionnaireResponseView opened =
                openIntake(tenantId, orgId, peopleId, staffId, null, null, "B_WORKSPACE");
        QuestionnaireResponse row = require(opened.getId());
        QuestionnaireDef q =
                catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode prefill = buildPrefill(tenantId, peopleId, q, false);
        row.setPrefillJson(JsonUtils.toJson(prefill));
        row.setAnswersJson("{}");
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        row.setChannel("B_WORKSPACE");
        ObjectNode complete = asObject(row.getCompletenessJson());
        complete.remove("reviewHints");
        complete.put("depth", IntakeDepth.MINIMAL.name());
        complete.put("depthLabel", IntakeDepth.MINIMAL.label());
        row.setCompletenessJson(JsonUtils.toJson(complete));
        EntityMeta.onUpdate(row);
        responseMapper.updateDraft(row);
    }

    /**
     * 对比「患者上一版已提交」与当前草稿答案，标出健管师改过的字段，写入 prefill.staffSuggested
     * 与 completeness.reviewHints，供 C 端高亮确认。
     */
    private void annotateStaffReviewHints(QuestionnaireResponse row, String staffIdHint) {
        ObjectNode prefill = asObject(row.getPrefillJson());
        ObjectNode answers = asObject(row.getAnswersJson());
        ObjectNode current = mergePrefillValues(prefill, answers);
        QuestionnaireResponse lastPatient = findLastPatientSubmitted(row.getTenantId(), row.getPeopleId());
        ObjectNode baseline =
                lastPatient == null ? JsonUtils.emptyObject() : resolveSubmittedAnswers(lastPatient);
        ArrayNode suggested = JsonUtils.mapper().createArrayNode();
        if (lastPatient != null) {
            Iterator<Map.Entry<String, JsonNode>> it = current.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String field = e.getKey();
                JsonNode curr = e.getValue();
                if (ArchiveFields.isEmpty(curr)) {
                    continue;
                }
                JsonNode base = baseline.get(field);
                if (jsonValueEquals(curr, base)) {
                    continue;
                }
                suggested.add(field);
                ObjectNode cell =
                        prefill.has(field) && prefill.get(field).isObject()
                                ? (ObjectNode) prefill.get(field)
                                : JsonUtils.emptyObject();
                cell.set("value", curr);
                cell.put("staffSuggested", true);
                if (!StringUtils.hasText(cell.path("updatedByType").asText(null))) {
                    cell.put("updatedByType", "STAFF");
                }
                if (!StringUtils.hasText(cell.path("sourceClientCode").asText(null))) {
                    cell.put("sourceClientCode", "B_WORKSPACE");
                }
                prefill.set(field, cell);
            }
        }
        row.setPrefillJson(JsonUtils.toJson(prefill));
        ObjectNode complete = asObject(row.getCompletenessJson());
        ObjectNode hints = JsonUtils.emptyObject();
        boolean confirmMode = lastPatient != null;
        hints.put("confirmMode", confirmMode);
        hints.put("staffSuggestedCount", suggested.size());
        hints.set("staffSuggestedFields", suggested);
        String staffName = resolveStaffDisplayName(staffIdHint);
        if (!StringUtils.hasText(staffName) && lastPatient != null) {
            // 回落：找最近一次 STAFF 提交人
            staffName = resolveStaffDisplayName(findLatestStaffActorId(row.getTenantId(), row.getPeopleId()));
        }
        if (StringUtils.hasText(staffName)) {
            hints.put("staffDisplayName", staffName);
        }
        if (lastPatient != null && lastPatient.getSubmittedAt() != null) {
            hints.put("previousSubmittedAt", lastPatient.getSubmittedAt().toString());
        }
        complete.set("reviewHints", hints);
        row.setCompletenessJson(JsonUtils.toJson(complete));
    }

    private QuestionnaireResponse findLastPatientSubmitted(String tenantId, String peopleId) {
        List<QuestionnaireResponse> rows = responseMapper.listSubmitted(tenantId, peopleId, PURPOSE_INTAKE, 30);
        if (rows == null) {
            return null;
        }
        for (QuestionnaireResponse r : rows) {
            if (r == null) {
                continue;
            }
            String by = r.getFilledByType();
            String ch = r.getChannel();
            if ("PATIENT".equalsIgnoreCase(by)
                    || "PEOPLE".equalsIgnoreCase(by)
                    || "C_APP".equalsIgnoreCase(ch)) {
                return r;
            }
        }
        return null;
    }

    private String findLatestStaffActorId(String tenantId, String peopleId) {
        List<QuestionnaireResponse> rows = responseMapper.listSubmitted(tenantId, peopleId, PURPOSE_INTAKE, 10);
        if (rows == null) {
            return null;
        }
        for (QuestionnaireResponse r : rows) {
            if (r != null && "STAFF".equalsIgnoreCase(r.getFilledByType()) && StringUtils.hasText(r.getFilledById())) {
                return r.getFilledById();
            }
        }
        return null;
    }

    private String resolveStaffDisplayName(String staffId) {
        if (!StringUtils.hasText(staffId)) {
            return "";
        }
        StaffProfile staff = staffProfileMapper.findById(staffId);
        if (staff == null || !StringUtils.hasText(staff.getDisplayName())) {
            return "";
        }
        return staff.getDisplayName().trim();
    }

    private static boolean jsonValueEquals(JsonNode a, JsonNode b) {
        if (ArchiveFields.isEmpty(a) && ArchiveFields.isEmpty(b)) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return Objects.equals(JsonUtils.toJson(a), JsonUtils.toJson(b));
    }

    /** C 端存草稿：全量答案保留，仅更新当前档位标记。 */
    @Transactional
    public QuestionnaireResponseView savePatientDraft(
            String id, String peopleId, String accountId, String answersJson, IntakeDepth depth) {
        QuestionnaireResponse row = require(id);
        assertPatientOwns(row, peopleId);
        if (!STATUS_DRAFT.equals(row.getStatus())) {
            throw new BusinessException("已提交的作答不能再改草稿");
        }
        IntakeDepth d = depth == null ? IntakeDepth.fromCompletenessJson(row.getCompletenessJson()) : depth;
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode answers = asObject(answersJson);
        // C 端不填管理方向 / 授权方式：由诉求与同意题推导
        ensureCareTracksFromAppeal(answers);
        ensurePatientConsentMethod(answers);
        row.setAnswersJson(JsonUtils.toJson(answers));
        row.setChannel("C_APP");
        row.setFilledByType("PATIENT");
        row.setFilledById(accountId);
        Function<String, JsonNode> lookup = answersLookup(answers);
        ObjectNode complete = completeness(q, answers, lookup, null);
        complete.put("depth", d.name());
        complete.put("depthLabel", d.label());
        row.setCompletenessJson(JsonUtils.toJson(complete));
        row.setHighlightsJson(JsonUtils.toJson(collectHighlights(q, lookup)));
        EntityMeta.onUpdate(row);
        responseMapper.updateDraft(row);
        return toPatientView(row, d);
    }

    /**
     * C 端初步交卷：按当前档位校验可见必填；不要求案头 AI 总结。
     * 语义是「待健管师确认」，正式办结由 B 端 staff submit 完成。
     */
    @Transactional
    public QuestionnaireResponseView submitPatientIntake(
            String id,
            String peopleId,
            String accountId,
            IntakeDepth depth,
            Map<String, JsonNode> conflictResolutions) {
        QuestionnaireResponse row = require(id);
        assertPatientOwns(row, peopleId);
        if (!STATUS_DRAFT.equals(row.getStatus())) {
            throw new BusinessException("作答已提交");
        }
        IntakeDepth d = depth == null ? IntakeDepth.fromCompletenessJson(row.getCompletenessJson()) : depth;
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode answers = asObject(row.getAnswersJson());
        ensureCareTracksFromAppeal(answers);
        ensurePatientConsentMethod(answers);
        catalog.dropHiddenAnswers(q, answers);
        row.setAnswersJson(JsonUtils.toJson(answers));
        Function<String, JsonNode> lookup = answersLookup(answers);
        List<String> missing = depthMissingFields(q, lookup, d);
        if (!missing.isEmpty()) {
            List<String> labels = new ArrayList<>();
            for (String code : missing) {
                labels.add(fieldCatalog.find(code).map(FieldDef::label).orElse(code));
                if (labels.size() >= 3) {
                    break;
                }
            }
            String detail = String.join("、", labels);
            if (missing.size() > labels.size()) {
                detail = detail + "等" + missing.size() + "项";
            }
            throw new BusinessException(400, "还有必填项未完成（" + detail + "），请补全后再提交");
        }

        ObjectNode prefill = asObject(row.getPrefillJson());
        ObjectNode changes = diffChanges(prefill, answers);
        ArrayNode conflicts = detectConflicts(row.getTenantId(), row.getPeopleId(), prefill, answers);
        if (conflicts.size() > 0) {
            if (conflictResolutions == null || conflictResolutions.isEmpty()) {
                throw new BusinessException(409, "存在字段冲突，请先选择保留值");
            }
            for (JsonNode c : conflicts) {
                String code = c.path("field").asText();
                JsonNode chosen = conflictResolutions.get(code);
                if (chosen != null) {
                    answers.set(code, chosen);
                }
            }
            lookup = answersLookup(answers);
            changes = diffChanges(prefill, answers);
        }

        ArrayNode highlights = collectHighlights(q, lookup);
        FieldWriteSource source = FieldWriteSource.of(
                "INTAKE_QUESTIONNAIRE",
                "C_APP",
                row.getId(),
                "PATIENT",
                accountId,
                row.getOrgId());
        writeBack(row, answers, prefill, source);
        activateEnrollments(row, answers);

        ObjectNode complete = completeness(q, answers, lookup, null);
        complete.put("depth", d.name());
        complete.put("depthLabel", d.label());
        putConfirmState(complete, CONFIRM_AWAITING_STAFF, row.getId());
        row.setAnswersJson(JsonUtils.toJson(answers));
        row.setChangesJson(JsonUtils.toJson(changes));
        row.setHighlightsJson(JsonUtils.toJson(highlights));
        row.setCompletenessJson(JsonUtils.toJson(complete));
        ObjectNode snapshot = JsonUtils.emptyObject();
        snapshot.put("questionnaire", q.key());
        snapshot.put("depth", d.name());
        snapshot.set("answers", answers);
        snapshot.set("highlights", highlights);
        row.setSnapshotJson(JsonUtils.toJson(snapshot));
        row.setSubmittedAt(LocalDateTime.now());
        row.setFilledByType("PATIENT");
        row.setFilledById(accountId);
        row.setChannel("C_APP");
        EntityMeta.onUpdate(row);
        int n = responseMapper.markSubmitted(row);
        if (n == 0) {
            throw new BusinessException("提交失败，请刷新后重试");
        }
        return toPatientView(require(row.getId()), d);
    }

    private void assertPatientOwns(QuestionnaireResponse row, String peopleId) {
        if (row == null || !peopleId.equals(row.getPeopleId())) {
            throw new BusinessException(403, "无权操作该问卷");
        }
        if (!PURPOSE_INTAKE.equals(row.getPurpose())) {
            throw new BusinessException(400, "非首诊作答");
        }
    }

    /**
     * 建档已写入的身份信息：C 端有值则不再追问（健管师已填姓名/性别/生日/手机）。
     */
    private static final java.util.Set<String> PATIENT_SKIP_IF_FILLED = java.util.Set.of(
            "profile.displayName", "profile.gender", "profile.birthday", "profile.mobile");

    /** C 端永不展示：系统代填或仅 B 端使用 */
    private static final java.util.Set<String> PATIENT_ALWAYS_HIDDEN = java.util.Set.of(
            "goal.careTracks", "consent.method", "consent.sensitiveHealth");

    /** 当前档位下 showIf 命中且 level 在档内的未填字段（跳过 C 端无法编辑的 LIST/外置题）。 */
    private List<String> depthMissingFields(
            QuestionnaireDef q, Function<String, JsonNode> lookup, IntakeDepth depth) {
        List<String> missing = new ArrayList<>();
        for (ModuleItem item : catalog.itemsOf(q, lookup)) {
            if ("STAFF".equals(item.level()) || !depth.includes(item.level())) {
                continue;
            }
            if (item.showIf() != null && !item.showIf().matches(lookup)) {
                continue;
            }
            if (isPatientUneditableField(item.field())) {
                continue;
            }
            if (PATIENT_ALWAYS_HIDDEN.contains(item.field())) {
                continue;
            }
            if (!patientDepthAllowsField(depth, item.field())) {
                continue;
            }
            if (isPatientSkipIfAlreadyFilled(item.field(), lookup)) {
                continue;
            }
            // 非必填自由文本：C 端可跳过，空答不挡提交（如 goal.appealText / goal.constraints）
            if (!"REQUIRED".equals(item.level()) && isOptionalFreeTextField(item.field())) {
                continue;
            }
            if (!isIntakeFieldFilled(item.field(), lookup)) {
                missing.add(item.field());
            }
        }
        return missing;
    }

    /** MINIMAL / QUICK 各自白名单；FULL 放开（仍不含 STAFF，由调用方过滤）。 */
    private static boolean patientDepthAllowsField(IntakeDepth depth, String field) {
        if (depth == IntakeDepth.MINIMAL) {
            return PatientCFastFields.includes(field);
        }
        if (depth == IntakeDepth.QUICK) {
            return PatientCQuickFields.includes(field);
        }
        return true;
    }

    /** TEXT 类选填：档位校验不强制。 */
    private boolean isOptionalFreeTextField(String field) {
        return fieldCatalog
                .find(field)
                .map(def -> def.type() == com.healix.core.field.FieldType.TEXT)
                .orElse(false);
    }

    /** 用药明细等 LIST / 外置题：C 端本期不强制、不展示编辑器。 */
    private boolean isPatientUneditableField(String field) {
        return fieldCatalog
                .find(field)
                .map(def -> def.external() || "LIST".equals(def.type() == null ? "" : def.type().name()))
                .orElse(false);
    }

    private boolean isPatientSkipIfAlreadyFilled(String field, Function<String, JsonNode> lookup) {
        return PATIENT_SKIP_IF_FILLED.contains(field) && isIntakeFieldFilled(field, lookup);
    }

    private QuestionnaireResponseView toPatientView(QuestionnaireResponse row, IntakeDepth depth) {
        QuestionnaireResponseView v = toView(row, true);
        if (v.getModules() == null) {
            return v;
        }
        Function<String, JsonNode> lookup =
                answersLookup(
                        mergePrefillValues(asObject(row.getPrefillJson()), asObject(row.getAnswersJson())));
        List<QuestionnaireResponseView.ModuleView> filtered = new ArrayList<>();
        for (QuestionnaireResponseView.ModuleView mv : v.getModules()) {
            if (mv.getItems() == null) {
                continue;
            }
            List<QuestionnaireResponseView.ItemView> items = new ArrayList<>();
            for (QuestionnaireResponseView.ItemView iv : mv.getItems()) {
                if ("STAFF".equals(iv.getLevel())) {
                    continue;
                }
                if (depth != null && !depth.includes(iv.getLevel())) {
                    continue;
                }
                if (!patientDepthAllowsField(depth, iv.getField())) {
                    continue;
                }
                if (isPatientUneditableField(iv.getField())) {
                    continue;
                }
                if (PATIENT_ALWAYS_HIDDEN.contains(iv.getField())) {
                    continue;
                }
                if (isPatientSkipIfAlreadyFilled(iv.getField(), lookup)) {
                    continue;
                }
                items.add(iv);
            }
            if (items.isEmpty()) {
                continue;
            }
            mv.setItems(items);
            filtered.add(mv);
        }
        v.setModules(filtered);
        ObjectNode complete = asObject(row.getCompletenessJson());
        if (depth != null) {
            complete.put("depth", depth.name());
            complete.put("depthLabel", depth.label());
        }
        // 附带本档缺失，供前端进度
        try {
            QuestionnaireDef q =
                    catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
            List<String> missing = depthMissingFields(q, lookup, depth == null ? IntakeDepth.MINIMAL : depth);
            ArrayNode arr = JsonUtils.mapper().createArrayNode();
            missing.forEach(arr::add);
            complete.set("depthMissing", arr);
            complete.put("depthMissingCount", missing.size());
        } catch (Exception ignored) {
            // ignore
        }
        v.setCompleteness(complete);
        return v;
    }

    /**
     * 打开升版 / 后补作答：只展示元数据仍为空的题（含 LATER）；草稿可续填。
     */
    @Transactional
    public QuestionnaireResponseView openSupplement(
            String tenantId, String orgId, String peopleId, String staffId, String channel) {
        QuestionnaireDef q = catalog.latest(Q_WL_INTAKE);
        List<IntakeStatusView.PendingField> pending = computePendingFields(tenantId, peopleId, q);
        if (pending.isEmpty()) {
            throw new BusinessException("当前无待补题目");
        }
        Set<String> filter = new LinkedHashSet<>();
        for (IntakeStatusView.PendingField p : pending) {
            filter.add(p.getField());
        }

        QuestionnaireResponse draft =
                responseMapper.findDraft(tenantId, peopleId, PURPOSE_SUPPLEMENT, null, null);
        ObjectNode prefill = buildPrefill(tenantId, peopleId, q);
        // 答案上下文与 pending 统计对齐：预填铺底，仅保留待补题上的草稿值
        // （避免草稿里被改窄的 careTracks/性别把模块藏掉，造成「N 项待补」与页内进度不一致）
        ObjectNode draftAnswers = draft != null ? asObject(draft.getAnswersJson()) : JsonUtils.emptyObject();
        ObjectNode answers = rebuildSupplementAnswers(prefill, draftAnswers, filter);
        ObjectNode complete = completeness(q, answers, answersLookup(answers), filter);
        ArrayNode supplementFields = JsonUtils.mapper().createArrayNode();
        filter.forEach(supplementFields::add);
        complete.set("supplementFields", supplementFields);
        complete.put("pendingCount", filter.size());

        if (draft != null) {
            draft.setQuestionnaireCode(q.code());
            draft.setQuestionnaireVersion(q.version());
            draft.setPrefillJson(JsonUtils.toJson(prefill));
            draft.setAnswersJson(JsonUtils.toJson(answers));
            draft.setCompletenessJson(JsonUtils.toJson(complete));
            if (channel != null && !channel.isBlank()) {
                draft.setChannel(channel);
            }
            draft.setFilledByType("STAFF");
            draft.setFilledById(staffId);
            EntityMeta.onUpdate(draft);
            responseMapper.updateDraft(draft);
            return toView(draft, true);
        }

        QuestionnaireResponse row = new QuestionnaireResponse();
        row.setTenantId(tenantId);
        row.setOrgId(orgId);
        row.setPeopleId(peopleId);
        row.setQuestionnaireCode(q.code());
        row.setQuestionnaireVersion(q.version());
        row.setPurpose(PURPOSE_SUPPLEMENT);
        row.setStatus(STATUS_DRAFT);
        row.setChannel(channel);
        row.setPrefillJson(JsonUtils.toJson(prefill));
        row.setAnswersJson(JsonUtils.toJson(answers));
        row.setCompletenessJson(JsonUtils.toJson(complete));
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        EntityMeta.onCreate(row);
        responseMapper.insert(row);
        return toView(row, true);
    }

    /**
     * 待补作答上下文：先铺预填已有值（管理方向、性别等），再叠待补题上的草稿填写。
     */
    private static ObjectNode rebuildSupplementAnswers(
            ObjectNode prefill, ObjectNode draftAnswers, Set<String> pendingFields) {
        ObjectNode out = JsonUtils.emptyObject();
        if (prefill != null) {
            prefill.fields().forEachRemaining(e -> {
                JsonNode cell = e.getValue();
                if (cell == null || !cell.isObject()) {
                    return;
                }
                JsonNode value = cell.get("value");
                if (!ArchiveFields.isEmpty(value)) {
                    out.set(e.getKey(), value.deepCopy());
                }
            });
        }
        if (draftAnswers != null && pendingFields != null) {
            for (String field : pendingFields) {
                JsonNode v = draftAnswers.get(field);
                if (!ArchiveFields.isEmpty(v)) {
                    out.set(field, v.deepCopy());
                }
            }
        }
        return out;
    }

    @Transactional
    public QuestionnaireResponseView saveDraft(
            String id, String staffId, String answersJson, String programCode, String channel) {
        return saveDraft(id, staffId, answersJson, programCode, channel, null);
    }

    /**
     * workbench 只记界面位置（阶段、来源、模块、快速/完整、导入原文），不进答案、不写档案。
     * 未传入时保留草稿里已有的界面状态。
     */
    @Transactional
    public QuestionnaireResponseView saveDraft(
            String id, String staffId, String answersJson, String programCode, String channel, JsonNode workbench) {
        QuestionnaireResponse row = require(id);
        if (!STATUS_DRAFT.equals(row.getStatus())) {
            throw new BusinessException("已提交的作答不能再改草稿");
        }
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode answers = asObject(answersJson);
        row.setAnswersJson(JsonUtils.toJson(answers));
        if (programCode != null && !programCode.isBlank()) {
            row.setProgramCode(programCode);
            applyEnrollment(row, row.getTenantId(), row.getOrgId(), row.getPeopleId(), staffId);
        }
        if (channel != null && !channel.isBlank()) {
            row.setChannel(channel);
        }
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        Function<String, JsonNode> lookup = answersLookup(answers);
        Set<String> filter = supplementFieldFilter(row);
        ObjectNode complete = completeness(q, answers, lookup, filter);
        if (filter != null) {
            ArrayNode supplementFields = JsonUtils.mapper().createArrayNode();
            filter.forEach(supplementFields::add);
            complete.set("supplementFields", supplementFields);
        }
        JsonNode ui = sanitizeWorkbench(workbench, row.getCompletenessJson());
        if (ui != null) {
            complete.set("workbench", ui);
        }
        row.setCompletenessJson(JsonUtils.toJson(complete));
        row.setHighlightsJson(JsonUtils.toJson(collectHighlights(q, lookup)));
        EntityMeta.onUpdate(row);
        responseMapper.updateDraft(row);
        return toView(row, true);
    }

    /** 只留界面恢复需要的几个字段，避免把任意 JSON 写进完整度。 */
    private static JsonNode sanitizeWorkbench(JsonNode incoming, String previousJson) {
        JsonNode previous = asObject(previousJson).path("workbench");
        JsonNode src = incoming != null && incoming.isObject() ? incoming : (previous.isObject() ? previous : null);
        if (src == null || !src.isObject()) {
            return null;
        }
        ObjectNode out = JsonUtils.emptyObject();
        putWorkbenchText(out, src, "stage", 16);
        putWorkbenchText(out, src, "source", 16);
        putWorkbenchText(out, src, "module", 80);
        if (src.path("quick").isBoolean()) {
            out.put("quick", src.path("quick").asBoolean());
        }
        JsonNode text = src.get("importText");
        if (text != null && text.isTextual()) {
            String value = text.asText("");
            if (value.length() > 2000) {
                value = value.substring(0, 2000);
            }
            if (!value.isBlank()) {
                out.put("importText", value);
            }
        }
        return out.isEmpty() ? null : out;
    }

    private static void putWorkbenchText(ObjectNode out, JsonNode src, String key, int max) {
        JsonNode node = src.get(key);
        if (node == null || !node.isTextual()) {
            return;
        }
        String text = node.asText("").trim();
        if (text.isEmpty() || text.length() > max) {
            if (text.length() > max) {
                text = text.substring(0, max);
            } else {
                return;
            }
        }
        if ("stage".equals(key) && !text.equals("choose") && !text.equals("import") && !text.equals("fill")) {
            return;
        }
        if ("source".equals(key)
                && !text.equals("blank")
                && !text.equals("history")
                && !text.equals("archive")
                && !text.equals("patient")) {
            return;
        }
        out.put(key, text);
    }

    @Transactional
    public QuestionnaireResponseView submit(String id, String staffId, Map<String, JsonNode> conflictResolutions) {
        return submit(id, staffId, conflictResolutions, false);
    }

    @Transactional
    public QuestionnaireResponseView submit(
            String id, String staffId, Map<String, JsonNode> conflictResolutions, boolean forceIncomplete) {
        QuestionnaireResponse row = require(id);
        if (!STATUS_DRAFT.equals(row.getStatus())) {
            throw new BusinessException("作答已提交");
        }
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        ObjectNode answers = asObject(row.getAnswersJson());
        catalog.dropHiddenAnswers(q, answers);
        Function<String, JsonNode> lookup = answersLookup(answers);
        Set<String> filter = supplementFieldFilter(row);
        ObjectNode complete = completeness(q, answers, lookup, filter);
        if (filter != null) {
            ArrayNode supplementFields = JsonUtils.mapper().createArrayNode();
            filter.forEach(supplementFields::add);
            complete.set("supplementFields", supplementFields);
        }
        if (complete.path("requiredMissing").isArray() && complete.get("requiredMissing").size() > 0) {
            if (!consentGranted(answers)) {
                throw new BusinessException(400, "请先完成隐私授权");
            }
            if (!forceIncomplete) {
                throw new BusinessException(400, "必收项未填全");
            }
        }
        // 正式首诊须有案头总结正文（可 AI 生成或手填）；待补问卷不强制
        if (PURPOSE_INTAKE.equals(row.getPurpose())) {
            JsonNode aiSummary = answers.get("staff.aiSummary");
            if (aiSummary == null || aiSummary.isNull() || !StringUtils.hasText(aiSummary.asText())) {
                throw new BusinessException(400, "请先生成或填写 AI 总结");
            }
        }

        ObjectNode prefill = asObject(row.getPrefillJson());
        ObjectNode changes = diffChanges(prefill, answers);
        ArrayNode conflicts = detectConflicts(row.getTenantId(), row.getPeopleId(), prefill, answers);
        if (conflicts.size() > 0) {
            if (conflictResolutions == null || conflictResolutions.isEmpty()) {
                throw new BusinessException(409, "存在字段冲突，请先选择保留值");
            }
            for (JsonNode c : conflicts) {
                String code = c.path("field").asText();
                JsonNode chosen = conflictResolutions.get(code);
                if (chosen != null) {
                    answers.set(code, chosen);
                }
            }
            lookup = answersLookup(answers);
            changes = diffChanges(prefill, answers);
        }

        ArrayNode highlights = collectHighlights(q, lookup);
        String bizCode = PURPOSE_ASSESSMENT.equals(row.getPurpose())
                ? "ASSESSMENT_QUESTIONNAIRE"
                : "INTAKE_QUESTIONNAIRE";
        FieldWriteSource source = FieldWriteSource.of(
                bizCode,
                "B_WORKSPACE",
                row.getId(),
                "STAFF",
                staffId,
                row.getOrgId());

        writeBack(row, answers, prefill, source);

        if (PURPOSE_INTAKE.equals(row.getPurpose())) {
            activateEnrollments(row, answers);
        }

        String sourcePatientId = complete.path("sourcePatientResponseId").asText(null);
        if (!StringUtils.hasText(sourcePatientId)) {
            QuestionnaireResponse awaiting =
                    findAwaitingStaffConfirmSubmit(row.getTenantId(), row.getPeopleId());
            if (awaiting != null) {
                sourcePatientId = awaiting.getId();
            }
        }
        putConfirmState(complete, CONFIRM_STAFF_CONFIRMED, sourcePatientId);
        if (PURPOSE_INTAKE.equals(row.getPurpose()) && StringUtils.hasText(sourcePatientId)) {
            markPatientSubmitStaffConfirmed(sourcePatientId, row.getId(), staffId);
        }

        row.setAnswersJson(JsonUtils.toJson(answers));
        row.setChangesJson(JsonUtils.toJson(changes));
        row.setHighlightsJson(JsonUtils.toJson(highlights));
        row.setCompletenessJson(JsonUtils.toJson(complete));
        ObjectNode snapshot = JsonUtils.emptyObject();
        snapshot.put("questionnaire", q.key());
        snapshot.set("answers", answers);
        snapshot.set("highlights", highlights);
        row.setSnapshotJson(JsonUtils.toJson(snapshot));
        row.setSubmittedAt(LocalDateTime.now());
        row.setFilledByType("STAFF");
        row.setFilledById(staffId);
        EntityMeta.onUpdate(row);
        int n = responseMapper.markSubmitted(row);
        if (n == 0) {
            throw new BusinessException("提交失败，请刷新后重试");
        }
        return toView(require(row.getId()), true);
    }

    /** 健管师打开草稿时：若有患者待确认交卷且草稿仍空，铺入患者答案并标确认态。 */
    private void seedStaffConfirmDraftIfNeeded(
            QuestionnaireResponse draft,
            String tenantId,
            String peopleId,
            String staffId,
            QuestionnaireDef q) {
        if (draft == null || !PURPOSE_INTAKE.equals(draft.getPurpose())) {
            return;
        }
        QuestionnaireResponse awaiting = findAwaitingStaffConfirmSubmit(tenantId, peopleId);
        if (awaiting == null) {
            return;
        }
        ObjectNode answers = asObject(draft.getAnswersJson());
        boolean blank = answersBlank(answers);
        ObjectNode patientAnswers = resolveSubmittedAnswers(awaiting);
        if (blank && !answersBlank(patientAnswers)) {
            draft.setAnswersJson(JsonUtils.toJson(patientAnswers.deepCopy()));
            answers = asObject(draft.getAnswersJson());
        }
        ObjectNode prefill = asObject(draft.getPrefillJson());
        if (prefill.isEmpty()) {
            prefill = buildPrefill(tenantId, peopleId, q, true);
        }
        // 患者答案写进预填 value，便于溯源展示
        Iterator<Map.Entry<String, JsonNode>> it = patientAnswers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (ArchiveFields.isEmpty(e.getValue())) {
                continue;
            }
            ObjectNode cell = prefill.has(e.getKey()) && prefill.get(e.getKey()).isObject()
                    ? (ObjectNode) prefill.get(e.getKey())
                    : JsonUtils.emptyObject();
            if (!cell.has("value") || ArchiveFields.isEmpty(cell.get("value"))) {
                cell.set("value", e.getValue());
            }
            if (!cell.has("updatedByType")) {
                cell.put("updatedByType", "PATIENT");
            }
            prefill.set(e.getKey(), cell);
        }
        draft.setPrefillJson(JsonUtils.toJson(prefill));
        Function<String, JsonNode> lookup = answersLookup(answersBlank(answers) ? patientAnswers : answers);
        ObjectNode complete = completeness(q, answersBlank(answers) ? patientAnswers : answers, lookup, null);
        putConfirmState(complete, CONFIRM_AWAITING_STAFF, awaiting.getId());
        IntakeDepth depth = IntakeDepth.fromCompletenessJson(awaiting.getCompletenessJson());
        complete.put("depth", depth.name());
        complete.put("depthLabel", depth.label());
        draft.setCompletenessJson(JsonUtils.toJson(complete));
        draft.setFilledByType("STAFF");
        draft.setFilledById(staffId);
        draft.setChannel("B_WORKSPACE");
    }

    private QuestionnaireResponse findAwaitingStaffConfirmSubmit(String tenantId, String peopleId) {
        List<QuestionnaireResponse> rows = responseMapper.listSubmitted(tenantId, peopleId, PURPOSE_INTAKE, 20);
        if (rows == null) {
            return null;
        }
        for (QuestionnaireResponse r : rows) {
            if (r == null || !STATUS_SUBMITTED.equals(r.getStatus())) {
                continue;
            }
            if (!isAwaitingStaffConfirm(r.getCompletenessJson())) {
                continue;
            }
            String by = r.getFilledByType();
            String ch = r.getChannel();
            if ("PATIENT".equalsIgnoreCase(by)
                    || "PEOPLE".equalsIgnoreCase(by)
                    || "C_APP".equalsIgnoreCase(ch)) {
                return r;
            }
        }
        return null;
    }

    private static boolean isAwaitingStaffConfirm(String completenessJson) {
        if (!StringUtils.hasText(completenessJson)) {
            return false;
        }
        JsonNode n = JsonUtils.readTree(completenessJson);
        if (n == null || !n.isObject()) {
            return false;
        }
        if (n.path("awaitingStaffConfirm").asBoolean(false)) {
            return true;
        }
        return CONFIRM_AWAITING_STAFF.equalsIgnoreCase(n.path("confirmState").asText(""));
    }

    private static void putConfirmState(ObjectNode complete, String state, String sourcePatientResponseId) {
        if (complete == null) {
            return;
        }
        complete.put("confirmState", state);
        boolean awaiting = CONFIRM_AWAITING_STAFF.equals(state);
        complete.put("awaitingStaffConfirm", awaiting);
        if (StringUtils.hasText(sourcePatientResponseId)) {
            complete.put("sourcePatientResponseId", sourcePatientResponseId);
        }
        if (!awaiting) {
            complete.put("awaitingStaffConfirm", false);
        }
    }

    /** 患者初交卷标记为已被健管师正式确认（留底，不改 answers）。 */
    private void markPatientSubmitStaffConfirmed(
            String patientResponseId, String staffResponseId, String staffId) {
        QuestionnaireResponse patient = responseMapper.findById(patientResponseId);
        if (patient == null) {
            return;
        }
        ObjectNode complete = asObject(patient.getCompletenessJson());
        putConfirmState(complete, CONFIRM_STAFF_CONFIRMED, patientResponseId);
        if (StringUtils.hasText(staffResponseId)) {
            complete.put("confirmedByResponseId", staffResponseId);
        }
        if (StringUtils.hasText(staffId)) {
            complete.put("confirmedByStaffId", staffId);
        }
        patient.setCompletenessJson(JsonUtils.toJson(complete));
        EntityMeta.onUpdate(patient);
        responseMapper.updateSubmittedCompleteness(patient);
    }

    private void writeBack(
            QuestionnaireResponse row, ObjectNode answers, ObjectNode prefill, FieldWriteSource source) {
        Map<String, JsonNode> meta = new LinkedHashMap<>();
        Map<String, JsonNode> profile = new LinkedHashMap<>();
        Map<String, JsonNode> metrics = new LinkedHashMap<>();
        Map<String, JsonNode> goals = new LinkedHashMap<>();
        Map<String, JsonNode> consents = new LinkedHashMap<>();
        Set<String> filter = supplementFieldFilter(row);

        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String code = e.getKey();
            JsonNode value = e.getValue();
            if (filter != null && !filter.contains(code)) {
                continue;
            }
            if (!isVisible(row, code, answersLookup(answers))) {
                continue; // 收起的显示条件题：草稿可留，提交不写回
            }
            // 拒绝脱敏占位写回，避免档案被污染成「已采集」
            if (isMaskedPlaceholder(value)) {
                continue;
            }
            FieldStore store;
            try {
                store = FieldStore.of(code);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            switch (store) {
                case BASIC, DISEASE -> meta.put(code, value);
                case PROFILE -> profile.put(code, value);
                case METRIC -> metrics.put(code, value);
                case GOAL -> goals.put(code, value);
                case CONSENT -> consents.put(code, value);
                case MEDICATION -> {
                    /* 见 writeMedications */
                }
                case ALLERGY -> {
                    /* 见 writeAllergies */
                }
                default -> {
                    /* lab/staff/measure：专属写或仅作答 */
                }
            }
        }
        if (!meta.isEmpty()) {
            peopleFieldService.write(row.getTenantId(), row.getPeopleId(), meta, source);
        }
        if (!profile.isEmpty()) {
            writeProfile(row.getPeopleId(), profile);
        }
        writeMetrics(row, metrics, prefill, source);
        writeGoals(row, goals, source);
        writeConsents(row, consents, source);
        if (filter == null || filter.contains(FIELD_MEDICATION_CURRENT)) {
            if (isVisible(row, FIELD_MEDICATION_CURRENT, answersLookup(answers))) {
                writeMedications(row, answers.get(FIELD_MEDICATION_CURRENT), source);
            }
        }
        writeAllergies(row, answers, filter, source);
    }

    private boolean isVisible(QuestionnaireResponse row, String field, Function<String, JsonNode> lookup) {
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        return catalog.fieldVisible(q, field, lookup);
    }

    private void writeProfile(String peopleId, Map<String, JsonNode> values) {
        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        if (profile == null) {
            throw new BusinessException("客户不存在");
        }
        boolean changed = false;
        for (Map.Entry<String, JsonNode> e : values.entrySet()) {
            String leaf = e.getKey().substring("profile.".length());
            String text = e.getValue() == null || e.getValue().isNull() ? null : e.getValue().asText(null);
            switch (leaf) {
                case "displayName" -> {
                    profile.setDisplayName(text);
                    changed = true;
                }
                case "gender" -> {
                    profile.setGender(text);
                    changed = true;
                }
                case "birthday" -> {
                    profile.setBirthday(text == null || text.isBlank() ? null : LocalDate.parse(text));
                    changed = true;
                }
                case "mobile" -> {
                    profile.setMobile(text);
                    changed = true;
                }
                case "wechatId" -> {
                    profile.setWechatId(text);
                    changed = true;
                }
                case "occupation" -> {
                    // ENUM 存码；档案展示用中文标签（未知码则原样写入，兼容历史自由文本）
                    final String occupationCode = text;
                    String occupationLabel = occupationCode;
                    if (occupationCode != null && !occupationCode.isBlank()) {
                        occupationLabel = fieldCatalog.catalogOptions("occupation").stream()
                                .filter(o -> occupationCode.equals(o.code()))
                                .map(com.healix.core.field.FieldOption::label)
                                .findFirst()
                                .orElse(occupationCode);
                    }
                    profile.setOccupation(occupationLabel);
                    changed = true;
                }
                case "maritalStatus" -> {
                    profile.setMaritalStatus(text);
                    changed = true;
                }
                case "workSchedule" -> {
                    profile.setWorkSchedule(text);
                    changed = true;
                }
                default -> {
                    /* 未支持列忽略 */
                }
            }
        }
        if (changed) {
            EntityMeta.onUpdate(profile);
            peopleProfileMapper.updateProfile(profile);
        }
    }

    private void writeMetrics(
            QuestionnaireResponse row,
            Map<String, JsonNode> metrics,
            ObjectNode prefill,
            FieldWriteSource source) {
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, JsonNode> e : metrics.entrySet()) {
            String metricType = e.getKey().substring("metric.".length());
            if (ArchiveFields.isEmpty(e.getValue())) {
                continue;
            }
            BigDecimal value = new BigDecimal(e.getValue().asText());
            JsonNode pref = prefill.path(e.getKey()).path("value");
            // 预填未改：仅当体征库已有同值时才跳过。
            // 否则「答卷/预填同源但从未写入 vital」会导致热量估算缺身高体重。
            if (!pref.isMissingNode() && !pref.isNull() && numbersEqual(pref, e.getValue())) {
                List<VitalRecord> latest = vitalRecordMapper.listByPeople(
                        row.getTenantId(), row.getPeopleId(), metricType, null, null, 1);
                if (!latest.isEmpty()
                        && latest.get(0).getValue() != null
                        && latest.get(0).getValue().compareTo(value) == 0) {
                    continue;
                }
            }
            vitalService.record(
                    row.getPeopleId(),
                    metricType,
                    value,
                    unitOf(metricType),
                    now,
                    VitalSourceEnum.INTAKE.name());
        }
    }

    /**
     * 首诊「在用药物明细」→ 用药清单：有 id 则更新，无 id 则新建（来源 INTAKE）。
     * 从列表移除的已有药不自动停用，避免误伤。
     */
    private void writeMedications(QuestionnaireResponse row, JsonNode value, FieldWriteSource source) {
        if (value == null || value.isNull() || value.isMissingNode() || ArchiveFields.isEmpty(value)) {
            return;
        }
        if (!value.isArray()) {
            return; // 旧文本答案忽略，避免脏写
        }
        String staffId = source.updatedById();
        String orgId = row.getOrgId();
        String tenantId = row.getTenantId();
        String peopleId = row.getPeopleId();
        for (JsonNode item : value) {
            if (item == null || !item.isObject()) {
                continue;
            }
            String drugName = textOrNull(item.get("drugName"));
            if (!StringUtils.hasText(drugName)) {
                drugName = textOrNull(item.get("name"));
            }
            if (!StringUtils.hasText(drugName)) {
                continue;
            }
            String usage = textOrNull(item.get("usageMethod"));
            if (!StringUtils.hasText(usage)) {
                usage = "ORAL";
            }
            MedicationCommand cmd = new MedicationCommand(
                    drugName.trim(),
                    usage.trim(),
                    textOrNull(item.get("frequency")),
                    textOrNull(item.get("doseAmount")),
                    textOrNull(item.get("doseUnit")),
                    parseLocalDate(item.get("startDate")),
                    parseLocalDate(item.get("stopDate")),
                    textOrNull(item.get("timingNote")),
                    parsePositiveInt(item.get("courseDays")),
                    item.path("hasAdverseReaction").asBoolean(false),
                    textOrNull(item.get("remark")),
                    MedicationStatusEnum.ACTIVE.name(),
                    textOrNull(item.get("drugCode")),
                    parseSlots(item.get("slots")));
            String existingId = textOrNull(item.get("id"));
            if (StringUtils.hasText(existingId)) {
                try {
                    medicationService.update(tenantId, orgId, peopleId, staffId, existingId, cmd);
                    continue;
                } catch (BusinessException ex) {
                    // id 失效则新建
                }
            }
            medicationService.create(
                    tenantId,
                    orgId,
                    peopleId,
                    staffId,
                    cmd,
                    MedicationSourceEnum.INTAKE.name(),
                    null);
        }
    }

    /**
     * 过敏：先写食物/药物明细（条目同步会把档案标成 HAS），再写 NKA/UNKNOWN 状态。
     * HAS 不可经 setStatus 直写；无明细时仅保留答题，不改档案。
     */
    private void writeAllergies(
            QuestionnaireResponse row, ObjectNode answers, Set<String> filter, FieldWriteSource source) {
        Function<String, JsonNode> lookup = answersLookup(answers);
        boolean touchFood = filter == null || filter.contains(FIELD_ALLERGY_FOOD);
        boolean touchDrug = filter == null || filter.contains(FIELD_ALLERGY_DRUG);
        boolean touchFoodTags = filter == null || filter.contains(FIELD_ALLERGY_FOOD_TAGS);
        boolean touchDrugTags = filter == null || filter.contains(FIELD_ALLERGY_DRUG_TAGS);
        boolean touchStatus = filter == null || filter.contains(FIELD_ALLERGY_STATUS);
        if (touchFoodTags && isVisible(row, FIELD_ALLERGY_FOOD_TAGS, lookup)) {
            writeAllergyTags(row, answers.get(FIELD_ALLERGY_FOOD_TAGS), AllergyCategoryEnum.FOOD, source);
            writeAllergyOtherNote(
                    row,
                    answers.get(FIELD_ALLERGY_FOOD_TAGS),
                    answers.get(FIELD_ALLERGY_FOOD_OTHER_NOTE),
                    AllergyCategoryEnum.FOOD,
                    source);
        }
        if (touchDrugTags && isVisible(row, FIELD_ALLERGY_DRUG_TAGS, lookup)) {
            writeAllergyTags(row, answers.get(FIELD_ALLERGY_DRUG_TAGS), AllergyCategoryEnum.DRUG, source);
            writeAllergyOtherNote(
                    row,
                    answers.get(FIELD_ALLERGY_DRUG_TAGS),
                    answers.get(FIELD_ALLERGY_DRUG_OTHER_NOTE),
                    AllergyCategoryEnum.DRUG,
                    source);
        }
        if (touchFood && isVisible(row, FIELD_ALLERGY_FOOD, lookup)) {
            writeAllergyItems(row, answers.get(FIELD_ALLERGY_FOOD), AllergyCategoryEnum.FOOD, source);
        }
        if (touchDrug && isVisible(row, FIELD_ALLERGY_DRUG, lookup)) {
            writeAllergyItems(row, answers.get(FIELD_ALLERGY_DRUG), AllergyCategoryEnum.DRUG, source);
        }
        if (touchStatus && isVisible(row, FIELD_ALLERGY_STATUS, lookup)) {
            writeAllergyStatus(row, answers.get(FIELD_ALLERGY_STATUS), source);
        }
    }

    /** C 端 PATIENT / 生活史 PEOPLE 写回走患者过敏接口；B 端 STAFF 走医护接口。 */
    private static boolean isPatientAllergyWriter(FieldWriteSource source) {
        String t = source == null ? null : source.updatedByType();
        return "PATIENT".equalsIgnoreCase(t) || "PEOPLE".equalsIgnoreCase(t);
    }

    /** C 端常见过敏 Tag → 过敏档案条目（字典码对齐 AllergenCatalog）。 */
    private void writeAllergyTags(
            QuestionnaireResponse row, JsonNode value, AllergyCategoryEnum category, FieldWriteSource source) {
        if (value == null || value.isNull() || value.isMissingNode() || !value.isArray()) {
            return;
        }
        String tenantId = row.getTenantId();
        String peopleId = row.getPeopleId();
        String staffId = source.updatedById();
        String orgId = row.getOrgId();
        boolean byPatient = isPatientAllergyWriter(source);
        for (JsonNode n : value) {
            String code = n == null || n.isNull() ? null : n.asText(null);
            if (!StringUtils.hasText(code) || "OTHER".equalsIgnoreCase(code.trim())) {
                continue;
            }
            var allergenOpt = AllergenCatalog.find(code.trim());
            if (allergenOpt.isEmpty() || allergenOpt.get().category() != category) {
                continue;
            }
            var allergen = allergenOpt.get();
            AllergyCommand cmd = new AllergyCommand(
                    category.name(),
                    allergen.code(),
                    allergen.label(),
                    allergen.defaultType() == null ? "ALLERGY" : allergen.defaultType().name(),
                    null,
                    null,
                    "UNKNOWN",
                    "ACTIVE",
                    "UNCONFIRMED",
                    null,
                    null,
                    "来自首诊点选");
            try {
                if (byPatient) {
                    allergyService.createByPatient(tenantId, peopleId, cmd);
                } else {
                    allergyService.createByStaff(tenantId, orgId, peopleId, staffId, cmd);
                }
            } catch (BusinessException ex) {
                // 重复等可忽略，避免阻断整卷提交
                log.debug(
                        "[Intake] allergy tag skip peopleId={} code={}: {}",
                        peopleId,
                        allergen.code(),
                        ex.getMessage());
            }
        }
    }

    /** Tags 含 OTHER 且有手填文案时，写入自由过敏原（无字典码）。 */
    private void writeAllergyOtherNote(
            QuestionnaireResponse row,
            JsonNode tags,
            JsonNode noteNode,
            AllergyCategoryEnum category,
            FieldWriteSource source) {
        if (tags == null || !tags.isArray()) {
            return;
        }
        boolean hasOther = false;
        for (JsonNode n : tags) {
            if (n != null && !n.isNull() && "OTHER".equalsIgnoreCase(n.asText("").trim())) {
                hasOther = true;
                break;
            }
        }
        if (!hasOther) {
            return;
        }
        String note = noteNode == null || noteNode.isNull() ? null : noteNode.asText(null);
        if (!StringUtils.hasText(note)) {
            return;
        }
        String name = note.trim();
        AllergyCommand cmd = new AllergyCommand(
                category.name(),
                null,
                name,
                "ALLERGY",
                null,
                null,
                "UNKNOWN",
                "ACTIVE",
                "UNCONFIRMED",
                null,
                null,
                "来自首诊「其他」手填");
        try {
            if (isPatientAllergyWriter(source)) {
                allergyService.createByPatient(row.getTenantId(), row.getPeopleId(), cmd);
            } else {
                allergyService.createByStaff(
                        row.getTenantId(), row.getOrgId(), row.getPeopleId(), source.updatedById(), cmd);
            }
        } catch (BusinessException ex) {
            log.debug(
                    "[Intake] allergy other-note skip peopleId={} name={}: {}",
                    row.getPeopleId(),
                    name,
                    ex.getMessage());
        }
    }

    private void writeAllergyItems(
            QuestionnaireResponse row, JsonNode value, AllergyCategoryEnum category, FieldWriteSource source) {
        if (value == null || value.isNull() || value.isMissingNode() || ArchiveFields.isEmpty(value)) {
            return;
        }
        if (!value.isArray()) {
            return;
        }
        String staffId = source.updatedById();
        String orgId = row.getOrgId();
        String tenantId = row.getTenantId();
        String peopleId = row.getPeopleId();
        boolean byPatient = isPatientAllergyWriter(source);
        for (JsonNode item : value) {
            if (item == null || !item.isObject()) {
                continue;
            }
            AllergyCommand cmd = toAllergyCommand(item, category);
            if (cmd == null) {
                continue;
            }
            String existingId = textOrNull(item.get("id"));
            if (StringUtils.hasText(existingId)) {
                try {
                    if (byPatient) {
                        allergyService.updateByPatient(tenantId, peopleId, existingId, cmd);
                    } else {
                        allergyService.updateByStaff(tenantId, orgId, peopleId, staffId, existingId, cmd);
                    }
                    continue;
                } catch (BusinessException ex) {
                    // id 失效则新建
                }
            }
            try {
                if (byPatient) {
                    allergyService.createByPatient(tenantId, peopleId, cmd);
                } else {
                    allergyService.createByStaff(tenantId, orgId, peopleId, staffId, cmd);
                }
            } catch (BusinessException ex) {
                // 与 tags 重复写入等同过敏原时忽略
                log.debug(
                        "[Intake] allergy item skip peopleId={} name={}: {}",
                        peopleId,
                        cmd.allergenName(),
                        ex.getMessage());
            }
        }
    }

    private AllergyCommand toAllergyCommand(JsonNode item, AllergyCategoryEnum category) {
        String allergenName = textOrNull(item.get("allergenName"));
        if (!StringUtils.hasText(allergenName)) {
            allergenName = textOrNull(item.get("name"));
        }
        if (!StringUtils.hasText(allergenName) && !StringUtils.hasText(textOrNull(item.get("allergenCode")))) {
            return null;
        }
        String allergyType = textOrNull(item.get("allergyType"));
        if (!StringUtils.hasText(allergyType)) {
            allergyType = "ALLERGY";
        }
        String severity = textOrNull(item.get("severity"));
        if (!StringUtils.hasText(severity)) {
            severity = "UNKNOWN";
        }
        String clinicalStatus = textOrNull(item.get("clinicalStatus"));
        if (!StringUtils.hasText(clinicalStatus)) {
            clinicalStatus = "ACTIVE";
        }
        String verification = textOrNull(item.get("verification"));
        if (!StringUtils.hasText(verification)) {
            verification = "CONFIRMED";
        }
        return new AllergyCommand(
                category.name(),
                textOrNull(item.get("allergenCode")),
                allergenName == null ? null : allergenName.trim(),
                allergyType.trim(),
                parseStringList(item.get("reactions")),
                textOrNull(item.get("reactionNote")),
                severity.trim(),
                clinicalStatus.trim(),
                verification.trim(),
                textOrNull(item.get("onsetText")),
                parseLocalDate(item.get("lastOccurrence")),
                textOrNull(item.get("note")));
    }

    private void writeAllergyStatus(QuestionnaireResponse row, JsonNode value, FieldWriteSource source) {
        if (value == null || value.isNull() || value.isMissingNode() || ArchiveFields.isEmpty(value)) {
            return;
        }
        String status = value.asText("").trim().toUpperCase(java.util.Locale.ROOT);
        if (!StringUtils.hasText(status)) {
            return;
        }
        // HAS 由条目写入后 syncProfile 标记；setStatus 禁止直写 HAS
        if (AllergyStatusEnum.HAS.name().equals(status)) {
            return;
        }
        if (!AllergyStatusEnum.NKA.name().equals(status) && !AllergyStatusEnum.UNKNOWN.name().equals(status)) {
            return;
        }
        try {
            if (isPatientAllergyWriter(source)) {
                allergyService.setStatusByPatient(row.getTenantId(), row.getPeopleId(), status);
            } else {
                allergyService.setStatusByStaff(
                        row.getTenantId(), row.getOrgId(), row.getPeopleId(), source.updatedById(), status);
            }
        } catch (BusinessException ex) {
            // 仍有生效条目时无法标 NKA：保留条目，不阻断整份问卷提交
            if (!AllergyStatusEnum.NKA.name().equals(status)) {
                throw ex;
            }
        }
    }

    private static List<String> parseStringList(JsonNode n) {
        if (n == null || n.isNull() || !n.isArray() || n.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode s : n) {
            if (s != null && StringUtils.hasText(s.asText())) {
                out.add(s.asText().trim());
            }
        }
        return out;
    }

    private static LocalDate parseLocalDate(JsonNode n) {
        if (n == null || n.isNull() || !StringUtils.hasText(n.asText())) {
            return null;
        }
        try {
            return LocalDate.parse(n.asText().trim());
        } catch (Exception ex) {
            return null;
        }
    }

    private static Integer parsePositiveInt(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) {
            return null;
        }
        int v = n.isNumber() ? n.asInt() : 0;
        if (!n.isNumber()) {
            try {
                v = Integer.parseInt(n.asText().trim());
            } catch (Exception ex) {
                return null;
            }
        }
        return v > 0 ? v : null;
    }

    private static List<String> parseSlots(JsonNode n) {
        if (n == null || n.isNull() || !n.isArray() || n.isEmpty()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonNode s : n) {
            if (s != null && StringUtils.hasText(s.asText())) {
                out.add(s.asText().trim());
            }
        }
        return out.isEmpty() ? List.of() : out;
    }

    private void writeGoals(QuestionnaireResponse row, Map<String, JsonNode> goals, FieldWriteSource source) {
        if (goals.isEmpty()) {
            return;
        }
        PeopleHealthGoal existing =
                row.getEnrollmentId() != null
                        ? goalMapper.findByEnrollment(row.getEnrollmentId())
                        : goalMapper.findLatestByPeople(row.getTenantId(), row.getPeopleId());
        PeopleHealthGoal g = existing != null ? existing : new PeopleHealthGoal();
        if (existing == null) {
            g.setTenantId(row.getTenantId());
            g.setOrgId(row.getOrgId());
            g.setPeopleId(row.getPeopleId());
            g.setEnrollmentId(row.getEnrollmentId());
        }
        if (goals.containsKey("goal.primaryAppeal")) {
            g.setPrimaryAppeal(serializePrimaryAppeal(goals.get("goal.primaryAppeal")));
        }
        if (goals.containsKey("goal.appealText")) {
            g.setAppealText(textOrNull(goals.get("goal.appealText")));
        }
        if (goals.containsKey("goal.doctorAdvised")) {
            String v = textOrNull(goals.get("goal.doctorAdvised"));
            g.setDoctorAdvised("YES".equalsIgnoreCase(v) || "true".equalsIgnoreCase(v) ? 1 : 0);
        }
        if (goals.containsKey("goal.mode")) {
            g.setGoalMode(textOrNull(goals.get("goal.mode")));
        }
        ObjectNode goalsJson = existing != null && existing.getGoalsJson() != null
                ? asObject(existing.getGoalsJson())
                : JsonUtils.emptyObject();
        ObjectNode answers = asObject(row.getAnswersJson());
        List<String> tracks = resolveCareTracks(answers, row.getProgramCode());
        if (!StringUtils.hasText(g.getGoalMode())) {
            g.setGoalMode(defaultGoalModeForTracks(tracks));
        }
        putWeightGoalMetric(
                goalsJson,
                goals.get("goal.targetWeightKg"),
                goals.get("goal.targetDate"),
                answers.get("metric.WEIGHT"));
        putGoalMetric(goalsJson, "WAIST", goals.get("goal.targetWaistCm"), null, answers.get("metric.WAIST"));
        putGoalMetric(goalsJson, "BODY_FAT", goals.get("goal.targetBodyFat"), null, answers.get("metric.BODY_FAT"));
        putGoalMetric(goalsJson, "HBA1C", goals.get("goal.targetHba1c"), null, answers.get("disease.diabetes.latestHba1c"));
        putGoalMetric(goalsJson, "FPG", goals.get("goal.targetFpg"), null, answers.get("disease.diabetes.latestFpg"));
        putGoalMetric(
                goalsJson,
                "BP_SYS",
                goals.get("goal.targetBpSys"),
                null,
                answers.get("disease.hypertension.latestSystolic"));
        putGoalMetric(
                goalsJson,
                "BP_DIA",
                goals.get("goal.targetBpDia"),
                null,
                answers.get("disease.hypertension.latestDiastolic"));
        Double height = numAnswer(answers.get("metric.HEIGHT"));
        Double weight = numAnswer(answers.get("metric.WEIGHT"));
        Double bmi = (height != null && height > 0 && weight != null)
                ? Math.round(weight / Math.pow(height / 100.0, 2) * 10) / 10.0
                : null;
        boolean lossBlocked = hasBlockHighlight(row);
        // 未纳入减重时不做体重下降目标的 BMI 硬校验
        ObjectNode goalsForValidate = tracks.contains(ProgramEnrollmentService.WEIGHT_LOSS)
                ? goalsJson
                : JsonUtils.emptyObject();
        var decision = com.healix.core.goal.support.HealthGoalRules.requireValid(
                g.getGoalMode(), bmi, lossBlocked, goalsForValidate, height);
        g.setGoalMode(decision.mode());
        g.setGoalsJson(JsonUtils.toJson(goalsJson));

        ObjectNode prefs = existing != null && existing.getPreferencesJson() != null
                ? asObject(existing.getPreferencesJson())
                : JsonUtils.emptyObject();
        putIfPresent(prefs, "careTracks", goals.get("goal.careTracks"));
        putIfPresent(prefs, "exerciseMinutesPerDay", goals.get("goal.exerciseMinutesPerDay"));
        putIfPresent(prefs, "dietEffort", goals.get("goal.dietEffort"));
        putIfPresent(prefs, "followupChannel", goals.get("goal.followupChannel"));
        putIfPresent(prefs, "followupFrequency", goals.get("goal.followupFrequency"));
        putIfPresent(prefs, "constraints", goals.get("goal.constraints"));
        g.setPreferencesJson(JsonUtils.toJson(prefs));
        g.setSource(source.sourceBizCode());
        g.setSourceRefId(source.sourceRefId());
        if (existing == null) {
            EntityMeta.onCreate(g);
            goalMapper.insert(g);
        } else {
            EntityMeta.onUpdate(g);
            goalMapper.update(g);
        }
    }

    private void writeConsents(
            QuestionnaireResponse row, Map<String, JsonNode> consents, FieldWriteSource source) {
        for (Map.Entry<String, JsonNode> e : consents.entrySet()) {
            String code = e.getKey().substring("consent.".length());
            if ("method".equals(code)) {
                continue;
            }
            String givenText = textOrNull(e.getValue());
            boolean given = "YES".equalsIgnoreCase(givenText) || "true".equalsIgnoreCase(givenText)
                    || "GIVEN".equalsIgnoreCase(givenText);
            String method = textOrNull(consents.get("consent.method"));
            PeopleConsent existing = consentMapper.findByPeopleAndCode(row.getPeopleId(), code);
            if (existing == null) {
                PeopleConsent c = new PeopleConsent();
                c.setTenantId(row.getTenantId());
                c.setOrgId(row.getOrgId());
                c.setPeopleId(row.getPeopleId());
                c.setConsentCode(code);
                c.setGiven(given ? 1 : 0);
                c.setMethod(method);
                c.setSourceRefId(source.sourceRefId());
                c.setRecordedByType(source.updatedByType());
                c.setRecordedById(source.updatedById());
                c.setRecordedAt(LocalDateTime.now());
                EntityMeta.onCreate(c);
                consentMapper.insert(c);
            } else {
                existing.setGiven(given ? 1 : 0);
                existing.setMethod(method);
                existing.setSourceRefId(source.sourceRefId());
                existing.setRecordedByType(source.updatedByType());
                existing.setRecordedById(source.updatedById());
                existing.setRecordedAt(LocalDateTime.now());
                EntityMeta.onUpdate(existing);
                consentMapper.update(existing);
            }
        }
    }

    private void applyEnrollment(
            QuestionnaireResponse row, String tenantId, String orgId, String peopleId, String staffId) {
        ObjectNode answers = asObject(row.getAnswersJson());
        List<String> tracks = resolveCareTracks(answers, row.getProgramCode());
        syncCareTracksAnswer(answers, tracks);
        row.setAnswersJson(JsonUtils.toJson(answers));

        if (tracks.isEmpty()) {
            row.setProgramCode(ProgramEnrollmentService.NONE);
            row.setEnrollmentId(null);
            return;
        }
        String primary = resolvePrimaryProgram(tracks, answers);
        row.setProgramCode(primary);
        PeopleProgramEnrollment primaryEn = null;
        for (String track : tracks) {
            PeopleProgramEnrollment en =
                    enrollmentService.ensureOnboarding(tenantId, orgId, peopleId, track, staffId);
            if (en != null && track.equals(primary)) {
                primaryEn = en;
            }
        }
        row.setEnrollmentId(primaryEn == null ? null : primaryEn.getId());
    }

    /** 提交时激活本次 careTracks 对应的全部入组。 */
    private void activateEnrollments(QuestionnaireResponse row, ObjectNode answers) {
        List<String> tracks = resolveCareTracks(answers, row.getProgramCode());
        if (tracks.isEmpty()) {
            return;
        }
        String primary = resolvePrimaryProgram(tracks, answers);
        for (String track : tracks) {
            PeopleProgramEnrollment open =
                    enrollmentService.findOpen(row.getTenantId(), row.getOrgId(), row.getPeopleId(), track);
            if (open == null) {
                open = enrollmentService.ensureOnboarding(
                        row.getTenantId(), row.getOrgId(), row.getPeopleId(), track, row.getFilledById());
            }
            if (open == null) {
                continue;
            }
            PeopleProgramEnrollment activated = enrollmentService.activate(open.getId(), row.getId());
            if (track.equals(primary)) {
                row.setEnrollmentId(activated.getId());
                row.setProgramCode(primary);
            }
        }
    }

    private static List<String> resolveCareTracks(ObjectNode answers, String programCode) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        JsonNode tracksNode = answers == null ? null : answers.get("goal.careTracks");
        boolean explicitNone = false;
        if (tracksNode != null && !tracksNode.isNull()) {
            if (tracksNode.isArray()) {
                for (JsonNode n : tracksNode) {
                    String t = n == null ? null : n.asText(null);
                    if (t == null || t.isBlank()) {
                        continue;
                    }
                    String code = t.trim().toUpperCase();
                    if (ProgramEnrollmentService.NONE.equals(code)) {
                        explicitNone = true;
                        continue;
                    }
                    if (ProgramEnrollmentService.isKnownProgram(code)) {
                        out.add(code);
                    }
                }
            } else if (tracksNode.isTextual()) {
                String code = tracksNode.asText().trim().toUpperCase();
                if (ProgramEnrollmentService.NONE.equals(code)) {
                    explicitNone = true;
                } else if (ProgramEnrollmentService.isKnownProgram(code)) {
                    out.add(code);
                }
            }
        }
        if (explicitNone) {
            return List.of();
        }
        if (out.isEmpty()) {
            out.addAll(suggestedCareTracksFromAppeal(answers == null ? null : answers.get("goal.primaryAppeal")));
        }
        if (out.isEmpty() && ProgramEnrollmentService.isKnownProgram(programCode)) {
            out.add(programCode.trim().toUpperCase());
        }
        return List.copyOf(out);
    }

    private static String resolvePrimaryProgram(List<String> tracks, ObjectNode answers) {
        if (tracks == null || tracks.isEmpty()) {
            return ProgramEnrollmentService.NONE;
        }
        // 多选诉求按优先级映射主项目：糖 > 压 > 减重相关
        for (String appeal : flattenAppealCodes(answers == null ? null : answers.get("goal.primaryAppeal"))) {
            String mapped = switch (appeal) {
                case "GLUCOSE" -> ProgramEnrollmentService.DIABETES;
                case "BP" -> ProgramEnrollmentService.HYPERTENSION;
                case "FAT_LOSS", "BODY_SHAPE", "LIPID", "METABOLIC" -> ProgramEnrollmentService.WEIGHT_LOSS;
                default -> null;
            };
            if (mapped != null && tracks.contains(mapped)) {
                return mapped;
            }
        }
        return tracks.get(0);
    }

    /** 核心诉求可单选或多选：库内存 JSON 数组字符串；历史单码仍兼容。 */
    private static String serializePrimaryAppeal(JsonNode node) {
        List<String> codes = flattenAppealCodes(node);
        if (codes.isEmpty()) {
            return null;
        }
        if (codes.size() == 1) {
            return codes.get(0);
        }
        ArrayNode arr = JsonUtils.mapper().createArrayNode();
        codes.forEach(arr::add);
        return JsonUtils.toJson(arr);
    }

    private static List<String> flattenAppealCodes(JsonNode node) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (node.isArray()) {
            node.forEach(n -> {
                String t = n == null ? null : n.asText(null);
                if (t != null && !t.isBlank()) {
                    out.add(t.trim().toUpperCase());
                }
            });
        } else if (node.isTextual()) {
            String raw = node.asText().trim();
            if (raw.startsWith("[")) {
                JsonNode parsed = JsonUtils.readTree(raw);
                return flattenAppealCodes(parsed);
            }
            if (raw.contains(",")) {
                for (String p : raw.split(",")) {
                    if (p != null && !p.isBlank()) {
                        out.add(p.trim().toUpperCase());
                    }
                }
            } else if (!raw.isBlank()) {
                out.add(raw.toUpperCase());
            }
        }
        return List.copyOf(out);
    }

    private static void syncCareTracksAnswer(ObjectNode answers, List<String> tracks) {
        if (answers == null) {
            return;
        }
        ArrayNode arr = JsonUtils.mapper().createArrayNode();
        if (tracks == null || tracks.isEmpty()) {
            arr.add(ProgramEnrollmentService.NONE);
        } else {
            for (String t : tracks) {
                arr.add(t);
            }
        }
        answers.set("goal.careTracks", arr);
    }

    /**
     * 由核心诉求推导管理方向（与 B 端 suggestedCareTracksFromAppeal 对齐）。
     * C 端不直接问 careTracks，但仍用它做专线模块 showIf / 入组。
     */
    static void ensureCareTracksFromAppeal(ObjectNode answers) {
        if (answers == null) {
            return;
        }
        syncCareTracksAnswer(answers, suggestedCareTracksFromAppeal(answers.get("goal.primaryAppeal")));
    }

    static List<String> suggestedCareTracksFromAppeal(JsonNode appealNode) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String code : flattenAppealCodes(appealNode)) {
            switch (code) {
                case "FAT_LOSS", "BODY_SHAPE", "LIPID" -> out.add(ProgramEnrollmentService.WEIGHT_LOSS);
                case "GLUCOSE" -> out.add(ProgramEnrollmentService.DIABETES);
                case "BP" -> out.add(ProgramEnrollmentService.HYPERTENSION);
                case "METABOLIC" -> {
                    out.add(ProgramEnrollmentService.WEIGHT_LOSS);
                    out.add(ProgramEnrollmentService.DIABETES);
                    out.add(ProgramEnrollmentService.HYPERTENSION);
                }
                default -> {
                    // 先了解看看 / 其他 / 睡眠肠胃等：不自动入专线
                }
            }
        }
        return List.copyOf(out);
    }

    /** C 端同意敏感信息处理后，授权方式记为电子（无需再问客户）。 */
    static void ensurePatientConsentMethod(ObjectNode answers) {
        if (answers == null) {
            return;
        }
        JsonNode given = answers.get("consent.sensitiveHealth");
        if (given == null || given.isNull()) {
            return;
        }
        String g = given.asText("");
        if (!"YES".equalsIgnoreCase(g) && !"true".equalsIgnoreCase(g)) {
            return;
        }
        JsonNode method = answers.get("consent.method");
        if (method == null || method.isNull() || method.asText("").isBlank()) {
            answers.put("consent.method", "ELECTRONIC");
        }
    }

    private static String defaultGoalModeForTracks(List<String> tracks) {
        if (tracks == null || tracks.isEmpty()) {
            return com.healix.core.goal.support.HealthGoalRules.MODE_MAINTAIN;
        }
        if (tracks.contains(ProgramEnrollmentService.WEIGHT_LOSS)) {
            return com.healix.core.goal.support.HealthGoalRules.MODE_LOSS;
        }
        if (tracks.contains(ProgramEnrollmentService.DIABETES)) {
            return com.healix.core.goal.support.HealthGoalRules.MODE_GLUCOSE_CONTROL;
        }
        if (tracks.contains(ProgramEnrollmentService.HYPERTENSION)) {
            return com.healix.core.goal.support.HealthGoalRules.MODE_BP_CONTROL;
        }
        return com.healix.core.goal.support.HealthGoalRules.MODE_MAINTAIN;
    }

    /**
     * 打开首诊预填：先铺「最近一次已提交答卷」，再用档案/元数据/指标/用药/过敏等最近值覆盖。
     * staff.* 案头字段不预填，避免把上次 AI 总结当成新答案。
     */
    private ObjectNode buildPrefill(String tenantId, String peopleId, QuestionnaireDef q) {
        return buildPrefill(tenantId, peopleId, q, true);
    }

    /**
     * @param seedSubmittedAnswers false 时不带入既往首诊/后补答卷（重发「清空」模式）
     */
    private ObjectNode buildPrefill(
            String tenantId, String peopleId, QuestionnaireDef q, boolean seedSubmittedAnswers) {
        peopleFieldService.ensureMigrated(tenantId, peopleId);
        ObjectNode out = JsonUtils.emptyObject();
        Set<String> fields = new LinkedHashSet<>();
        for (ModuleItem item : catalog.itemsOf(q)) {
            fields.add(item.field());
        }
        if (seedSubmittedAnswers) {
            seedLastSubmittedAnswers(out, tenantId, peopleId, PURPOSE_INTAKE, fields);
            seedLastSubmittedAnswers(out, tenantId, peopleId, PURPOSE_SUPPLEMENT, fields);
        }

        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        AllergySummaryDto allergySummary = null;
        boolean allergyLoaded = false;
        for (String code : fields) {
            FieldStore store;
            try {
                store = FieldStore.of(code);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (store.responseOnly()) {
                continue;
            }
            ObjectNode cell = JsonUtils.emptyObject();
            switch (store) {
                case PROFILE -> {
                    JsonNode v = readProfile(profile, code);
                    if (!ArchiveFields.isEmpty(v)) {
                        cell.set("value", v);
                        cell.put("sourceBizCode", "PROFILE");
                        out.set(code, cell);
                    }
                }
                case BASIC, DISEASE -> {
                    Optional<FieldValue> fv = peopleFieldService.read(tenantId, peopleId, code);
                    if (fv.isPresent()
                            && !ArchiveFields.isEmpty(fv.get().value())
                            && !isMaskedPlaceholder(fv.get().value())) {
                        FieldValue f = fv.get();
                        cell.set("value", f.value());
                        cell.put("sourceBizCode", nullToEmpty(f.sourceBizCode()));
                        cell.put("sourceClientCode", nullToEmpty(f.sourceClientCode()));
                        cell.put("sourceRefId", nullToEmpty(f.sourceRefId()));
                        cell.put("updatedByType", nullToEmpty(f.updatedByType()));
                        cell.put("updatedById", nullToEmpty(f.updatedById()));
                        if (f.gmtModified() != null) {
                            cell.put("gmtModified", f.gmtModified().toString());
                        }
                        out.set(code, cell);
                    }
                }
                case METRIC -> {
                    String metricType = code.substring("metric.".length());
                    List<VitalRecord> latest =
                            vitalRecordMapper.listByPeople(tenantId, peopleId, metricType, null, null, 1);
                    if (!latest.isEmpty()) {
                        VitalRecord r = latest.get(0);
                        cell.put("value", r.getValue());
                        cell.put("sourceBizCode", r.getSource());
                        if (r.getRecordedAt() != null) {
                            cell.put("recordedAt", r.getRecordedAt().toString());
                        }
                        out.set(code, cell);
                    }
                }
                case MEDICATION -> {
                    if (!FIELD_MEDICATION_CURRENT.equals(code)) {
                        break;
                    }
                    ArrayNode meds = medicationPrefillArray(tenantId, peopleId);
                    if (!meds.isEmpty()) {
                        cell.set("value", meds);
                        cell.put("sourceBizCode", "MEDICATION");
                        out.set(code, cell);
                    }
                }
                case ALLERGY -> {
                    if (!allergyLoaded) {
                        allergySummary = allergyService.summaryForPatient(tenantId, peopleId);
                        allergyLoaded = true;
                    }
                    if (FIELD_ALLERGY_STATUS.equals(code)) {
                        // 未询问不预填，避免首诊把「未采」当成已答
                        if (allergySummary != null
                                && StringUtils.hasText(allergySummary.status())
                                && !AllergyStatusEnum.UNKNOWN.name().equals(allergySummary.status())) {
                            cell.put("value", allergySummary.status());
                            cell.put("sourceBizCode", "ALLERGY");
                            out.set(code, cell);
                        }
                    } else if (FIELD_ALLERGY_FOOD.equals(code) || FIELD_ALLERGY_DRUG.equals(code)) {
                        String want =
                                FIELD_ALLERGY_FOOD.equals(code)
                                        ? AllergyCategoryEnum.FOOD.name()
                                        : AllergyCategoryEnum.DRUG.name();
                        ArrayNode arr = allergyPrefillArray(allergySummary, want);
                        if (!arr.isEmpty()) {
                            cell.set("value", arr);
                            cell.put("sourceBizCode", "ALLERGY");
                            out.set(code, cell);
                        }
                    }
                }
                default -> {
                    /* goal/consent 等：保留上面「上次答卷」预填 */
                }
            }
        }
        return out;
    }

    private void seedLastSubmittedAnswers(
            ObjectNode out, String tenantId, String peopleId, String purpose, Set<String> fields) {
        // 按提交时间倒序；跳过「已采集」占位，让更早的真实作答顶上
        List<QuestionnaireResponse> rows = responseMapper.listSubmitted(tenantId, peopleId, purpose, 30);
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (QuestionnaireResponse last : rows) {
            ObjectNode answers = resolveSubmittedAnswers(last);
            Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                String code = e.getKey();
                if (!fields.contains(code)
                        || ArchiveFields.isEmpty(e.getValue())
                        || isMaskedPlaceholder(e.getValue())) {
                    continue;
                }
                if (out.has(code) && !isMaskedPrefillCell(out.get(code))) {
                    continue; // 已有更新的真实值
                }
                try {
                    FieldStore store = FieldStore.of(code);
                    // staff.*（如 AI 总结）每次重填，不带入预填；
                    // measure.* 必须带入，否则 responseOnly 永远进不了档案，待补会永远挂「这些数据怎么来的？」
                    if (store == FieldStore.RESPONSE_STAFF) {
                        continue;
                    }
                } catch (IllegalArgumentException ignored) {
                    // 未知前缀仍可作答内预填
                }
                ObjectNode cell = JsonUtils.emptyObject();
                cell.set("value", e.getValue());
                cell.put("sourceBizCode", "INTAKE_QUESTIONNAIRE");
                cell.put("sourceRefId", last.getId());
                // 溯源：C 端患者自填 vs B 端健管师录入
                String channel = last.getChannel();
                String filledByType = last.getFilledByType();
                if (!StringUtils.hasText(filledByType)) {
                    filledByType = "C_APP".equalsIgnoreCase(channel) ? "PATIENT" : "STAFF";
                }
                String client =
                        "C_APP".equalsIgnoreCase(channel)
                                ? "C_APP"
                                : (StringUtils.hasText(channel) ? "B_WORKSPACE" : null);
                if (StringUtils.hasText(client)) {
                    cell.put("sourceClientCode", client);
                }
                cell.put("updatedByType", filledByType);
                if (StringUtils.hasText(last.getFilledById())) {
                    cell.put("updatedById", last.getFilledById());
                }
                if (last.getSubmittedAt() != null) {
                    cell.put("gmtModified", last.getSubmittedAt().toString());
                }
                out.set(code, cell);
            }
        }
    }

    private static ObjectNode resolveSubmittedAnswers(QuestionnaireResponse row) {
        JsonNode snap = JsonUtils.readTree(row.getSnapshotJson() == null ? "null" : row.getSnapshotJson());
        if (snap != null && snap.isObject() && snap.path("answers").isObject()) {
            return (ObjectNode) snap.get("answers");
        }
        return asObject(row.getAnswersJson());
    }

    private static boolean answersBlank(ObjectNode answers) {
        if (answers == null || answers.isEmpty()) {
            return true;
        }
        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            if (!ArchiveFields.isEmpty(it.next().getValue())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMaskedPlaceholder(JsonNode value) {
        if (value == null || value.isNull() || !value.isTextual()) {
            return false;
        }
        return SensitiveFieldMask.MASKED.equals(value.asText());
    }

    private static boolean isMaskedPrefillCell(JsonNode cell) {
        if (cell == null || !cell.isObject()) {
            return isMaskedPlaceholder(cell);
        }
        return isMaskedPlaceholder(cell.get("value"));
    }

    /**
     * 详情/读接口：把答卷里被脱敏写脏的「已采集」替换为同客户历史答卷中最近一次真实值。
     */
    private ObjectNode healMaskedAnswers(String tenantId, String peopleId, ObjectNode answers) {
        if (answers == null || answers.isEmpty()) {
            return answers;
        }
        List<String> maskedCodes = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (isMaskedPlaceholder(e.getValue())) {
                maskedCodes.add(e.getKey());
            }
        }
        if (maskedCodes.isEmpty()) {
            return answers;
        }
        Map<String, JsonNode> recovered = new LinkedHashMap<>();
        for (String purpose : List.of(PURPOSE_INTAKE, PURPOSE_SUPPLEMENT)) {
            List<QuestionnaireResponse> rows = responseMapper.listSubmitted(tenantId, peopleId, purpose, 30);
            if (rows == null) {
                continue;
            }
            for (QuestionnaireResponse hist : rows) {
                ObjectNode histAnswers = resolveSubmittedAnswers(hist);
                for (String code : maskedCodes) {
                    if (recovered.containsKey(code)) {
                        continue;
                    }
                    JsonNode v = histAnswers.get(code);
                    if (!ArchiveFields.isEmpty(v) && !isMaskedPlaceholder(v)) {
                        recovered.put(code, v);
                    }
                }
            }
        }
        if (recovered.isEmpty()) {
            return answers;
        }
        ObjectNode healed = answers.deepCopy();
        for (Map.Entry<String, JsonNode> e : recovered.entrySet()) {
            healed.set(e.getKey(), e.getValue());
        }
        return healed;
    }

    private ArrayNode allergyPrefillArray(AllergySummaryDto summary, String category) {
        ArrayNode arr = JsonUtils.mapper().createArrayNode();
        if (summary == null || summary.items() == null) {
            return arr;
        }
        for (AllergyItemDto m : summary.items()) {
            if (m == null || !category.equals(m.category()) || !StringUtils.hasText(m.allergenName())) {
                continue;
            }
            ObjectNode o = JsonUtils.emptyObject();
            o.put("id", m.id());
            o.put("category", m.category());
            if (StringUtils.hasText(m.allergenCode())) {
                o.put("allergenCode", m.allergenCode());
            }
            o.put("allergenName", m.allergenName());
            if (StringUtils.hasText(m.allergyType())) {
                o.put("allergyType", m.allergyType());
            }
            ArrayNode reactions = o.putArray("reactions");
            if (m.reactions() != null) {
                for (String r : m.reactions()) {
                    if (StringUtils.hasText(r)) {
                        reactions.add(r);
                    }
                }
            }
            if (StringUtils.hasText(m.reactionNote())) {
                o.put("reactionNote", m.reactionNote());
            }
            if (StringUtils.hasText(m.severity())) {
                o.put("severity", m.severity());
            }
            if (StringUtils.hasText(m.clinicalStatus())) {
                o.put("clinicalStatus", m.clinicalStatus());
            }
            if (StringUtils.hasText(m.verification())) {
                o.put("verification", m.verification());
            }
            if (StringUtils.hasText(m.onsetText())) {
                o.put("onsetText", m.onsetText());
            }
            if (m.lastOccurrence() != null) {
                o.put("lastOccurrence", m.lastOccurrence().toString());
            }
            if (StringUtils.hasText(m.note())) {
                o.put("note", m.note());
            }
            arr.add(o);
        }
        return arr;
    }

    private ArrayNode medicationPrefillArray(String tenantId, String peopleId) {
        ArrayNode arr = JsonUtils.mapper().createArrayNode();
        List<MedicationViewDto> rows =
                medicationService.listForPatient(tenantId, peopleId, MedicationStatusEnum.ACTIVE.name());
        for (MedicationViewDto m : rows) {
            if (m == null || !StringUtils.hasText(m.getDrugName())) {
                continue;
            }
            ObjectNode o = JsonUtils.emptyObject();
            o.put("id", m.getId());
            o.put("drugName", m.getDrugName());
            if (StringUtils.hasText(m.getDrugCode())) {
                o.put("drugCode", m.getDrugCode());
            }
            if (StringUtils.hasText(m.getUsageMethod())) {
                o.put("usageMethod", m.getUsageMethod());
            }
            if (StringUtils.hasText(m.getFrequency())) {
                o.put("frequency", m.getFrequency());
            }
            if (StringUtils.hasText(m.getDoseAmount())) {
                o.put("doseAmount", m.getDoseAmount());
            }
            if (StringUtils.hasText(m.getDoseUnit())) {
                o.put("doseUnit", m.getDoseUnit());
            }
            if (StringUtils.hasText(m.getTimingNote())) {
                o.put("timingNote", m.getTimingNote());
            }
            if (m.getStartDate() != null) {
                o.put("startDate", m.getStartDate().toString());
            }
            if (m.getStopDate() != null) {
                o.put("stopDate", m.getStopDate().toString());
            }
            if (m.getCourseDays() != null && m.getCourseDays() > 0) {
                o.put("courseDays", m.getCourseDays());
                o.put("courseMode", "days");
            } else {
                o.put("courseMode", "long");
            }
            o.put("hasAdverseReaction", Boolean.TRUE.equals(m.getHasAdverseReaction()));
            if (StringUtils.hasText(m.getRemark())) {
                o.put("remark", m.getRemark());
            }
            if (m.getSuggestedSlots() != null && !m.getSuggestedSlots().isEmpty() && m.isSlotsCustom()) {
                ArrayNode slots = o.putArray("slots");
                for (String s : m.getSuggestedSlots()) {
                    slots.add(s);
                }
            }
            arr.add(o);
        }
        return arr;
    }

    private static JsonNode readProfile(PeopleProfile profile, String code) {
        if (profile == null) {
            return null;
        }
        String leaf = code.substring("profile.".length());
        return switch (leaf) {
            case "displayName" -> textNode(profile.getDisplayName());
            case "gender" -> textNode(profile.getGender());
            case "birthday" -> profile.getBirthday() == null ? null : textNode(profile.getBirthday().toString());
            case "mobile" -> textNode(profile.getMobile());
            case "wechatId" -> textNode(profile.getWechatId());
            case "occupation" -> textNode(profile.getOccupation());
            case "maritalStatus" -> textNode(profile.getMaritalStatus());
            case "workSchedule" -> textNode(profile.getWorkSchedule());
            default -> null;
        };
    }

    private ObjectNode completeness(
            QuestionnaireDef q, ObjectNode answers, Function<String, JsonNode> lookup, Set<String> fieldFilter) {
        int reqTotal = 0, reqDone = 0, firstTotal = 0, firstDone = 0, allTotal = 0, allDone = 0;
        ArrayNode requiredMissing = JsonUtils.mapper().createArrayNode();
        ArrayNode firstMissing = JsonUtils.mapper().createArrayNode();
        for (ModuleItem item : catalog.itemsOf(q, lookup)) {
            if (fieldFilter != null && !fieldFilter.contains(item.field())) {
                continue;
            }
            if (item.showIf() != null && !item.showIf().matches(lookup)) {
                continue;
            }
            allTotal++;
            boolean filled = isIntakeFieldFilled(item.field(), lookup);
            if (filled) {
                allDone++;
            }
            if ("REQUIRED".equals(item.level())) {
                reqTotal++;
                if (filled) {
                    reqDone++;
                } else {
                    requiredMissing.add(item.field());
                }
            } else if ("FIRST_VISIT".equals(item.level())) {
                firstTotal++;
                if (filled) {
                    firstDone++;
                } else {
                    firstMissing.add(item.field());
                }
            }
        }
        ObjectNode out = JsonUtils.emptyObject();
        out.put("requiredDone", reqDone);
        out.put("requiredTotal", reqTotal);
        out.put("firstVisitDone", firstDone);
        out.put("firstVisitTotal", firstTotal);
        out.put("allDone", allDone);
        out.put("allTotal", allTotal);
        out.set("requiredMissing", requiredMissing);
        out.set("firstVisitMissing", firstMissing);
        return out;
    }

    private List<IntakeStatusView.PendingField> computePendingFields(
            String tenantId, String peopleId, QuestionnaireDef q) {
        ObjectNode prefill = buildPrefill(tenantId, peopleId, q);
        Function<String, JsonNode> lookup = code -> {
            JsonNode cell = prefill.get(code);
            return cell == null ? null : cell.get("value");
        };
        List<IntakeStatusView.PendingField> pending = new ArrayList<>();
        for (QuestionnaireDef.ModuleRef ref : q.modules()) {
            if (ref.showIf() != null && !ref.showIf().matches(lookup)) {
                continue;
            }
            ModuleDef m = catalog.requireModule(ref.code(), ref.version());
            for (ModuleItem item : m.items()) {
                if ("STAFF".equals(item.level())) {
                    continue;
                }
                if (item.showIf() != null && !item.showIf().matches(lookup)) {
                    continue;
                }
                if (isIntakeFieldFilled(item.field(), lookup)) {
                    continue;
                }
                IntakeStatusView.PendingField p = new IntakeStatusView.PendingField();
                p.setField(item.field());
                p.setLabel(item.label());
                p.setLevel(item.level());
                p.setModuleCode(m.code());
                p.setModuleTitle(m.title());
                pending.add(p);
            }
        }
        return pending;
    }

    /**
     * 过敏选 HAS 后食物/药物两类都会展示：一类已有明细（LIST 或 Tag）时，另一类空视为「该类无」，
     * 避免档案里只有食物过敏时药物过敏一直挂「1 项待补」。
     */
    /** 强行提交的唯一豁免：隐私授权两项都已勾选。其它必收项仍默认拦截。 */
    private boolean consentGranted(ObjectNode answers) {
        if (answers == null) {
            return false;
        }
        return !ArchiveFields.isEmpty(answers.get("consent.sensitiveHealth"))
                && !ArchiveFields.isEmpty(answers.get("consent.method"));
    }

    private boolean isIntakeFieldFilled(String field, Function<String, JsonNode> lookup) {
        if (!ArchiveFields.isEmpty(lookup.apply(field))) {
            return true;
        }
        String other = allergySiblingField(field);
        if (other == null) {
            return false;
        }
        JsonNode status = lookup.apply(FIELD_ALLERGY_STATUS);
        if (status == null || status.isNull() || !"HAS".equalsIgnoreCase(status.asText())) {
            return false;
        }
        return !ArchiveFields.isEmpty(lookup.apply(other));
    }

    /** 食物/药物过敏 LIST 或 Tag 的成对字段；非过敏明细返回 null。 */
    private static String allergySiblingField(String field) {
        if (FIELD_ALLERGY_FOOD.equals(field)) {
            return FIELD_ALLERGY_DRUG;
        }
        if (FIELD_ALLERGY_DRUG.equals(field)) {
            return FIELD_ALLERGY_FOOD;
        }
        if (FIELD_ALLERGY_FOOD_TAGS.equals(field)) {
            return FIELD_ALLERGY_DRUG_TAGS;
        }
        if (FIELD_ALLERGY_DRUG_TAGS.equals(field)) {
            return FIELD_ALLERGY_FOOD_TAGS;
        }
        return null;
    }

    private Set<String> supplementFieldFilter(QuestionnaireResponse row) {
        if (!PURPOSE_SUPPLEMENT.equals(row.getPurpose())) {
            return null;
        }
        JsonNode c = JsonUtils.readTree(
                row.getCompletenessJson() == null || row.getCompletenessJson().isBlank()
                        ? "{}"
                        : row.getCompletenessJson());
        JsonNode arr = c.get("supplementFields");
        if (arr == null || !arr.isArray() || arr.isEmpty()) {
            return null;
        }
        Set<String> out = new LinkedHashSet<>();
        arr.forEach(n -> {
            if (n != null && n.isTextual() && !n.asText().isBlank()) {
                out.add(n.asText());
            }
        });
        return out.isEmpty() ? null : out;
    }

    private ArrayNode collectHighlights(QuestionnaireDef q, Function<String, JsonNode> lookup) {
        // 同题多规则命中时合并：取最高级别，方案影响 / 追问去重拼接
        Map<String, ObjectNode> byField = new LinkedHashMap<>();
        for (ModuleItem item : catalog.itemsOf(q, lookup)) {
            if (item.showIf() != null && !item.showIf().matches(lookup)) {
                continue;
            }
            JsonNode answer = lookup.apply(item.field());
            for (HighlightRule rule : item.highlights()) {
                if (!highlightMatches(rule, item.field(), answer, lookup)) {
                    continue;
                }
                ObjectNode prev = byField.get(item.field());
                if (prev == null) {
                    ObjectNode hit = JsonUtils.emptyObject();
                    hit.put("field", item.field());
                    if (StringUtils.hasText(item.label())) {
                        hit.put("label", item.label());
                    }
                    hit.put("severity", rule.severity());
                    if (rule.planEffect() != null) {
                        hit.put("planEffect", rule.planEffect());
                    }
                    if (rule.followUp() != null) {
                        hit.put("followUp", rule.followUp());
                    }
                    String answerDisplay = CarePlanPromptContextSupport.formatAnswerDisplay(item.field(), answer);
                    if (StringUtils.hasText(answerDisplay)) {
                        hit.put("answerDisplay", answerDisplay);
                    }
                    byField.put(item.field(), hit);
                    continue;
                }
                if (highlightSeverityRank(rule.severity())
                        > highlightSeverityRank(prev.path("severity").asText())) {
                    prev.put("severity", rule.severity());
                }
                mergeHighlightText(prev, "planEffect", rule.planEffect(), "；");
                mergeHighlightText(prev, "followUp", rule.followUp(), " ");
            }
        }
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        byField.values().forEach(out::add);
        return out;
    }

    private static int highlightSeverityRank(String severity) {
        if (!StringUtils.hasText(severity)) {
            return 0;
        }
        return switch (severity.trim().toUpperCase()) {
            case "BLOCK" -> 3;
            case "REFER" -> 2;
            case "CAUTION" -> 1;
            default -> 0;
        };
    }

    private static void mergeHighlightText(ObjectNode hit, String key, String next, String sep) {
        if (!StringUtils.hasText(next)) {
            return;
        }
        String cur = hit.path(key).asText("");
        if (!StringUtils.hasText(cur)) {
            hit.put(key, next.trim());
            return;
        }
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        for (String p : cur.split(java.util.regex.Pattern.quote(sep))) {
            if (StringUtils.hasText(p)) {
                parts.add(p.trim());
            }
        }
        parts.add(next.trim());
        hit.put(key, String.join(sep, parts));
    }

    /**
     * 高亮判定：普通 when 走 {@link HighlightRule#matches}；BMI / 目标BMI / 年龄需上下文。
     * 缺身高或生日时不算命中，避免「还没填体测就提示目标 BMI 过低」。
     */
    private static boolean highlightMatches(
            HighlightRule rule, String field, JsonNode answer, Function<String, JsonNode> lookup) {
        JsonNode when = rule.when();
        if (when != null && when.has("computed")) {
            Double num = resolveHighlightComputed(when.path("computed").asText(""), answer, lookup);
            if (num == null || !when.has("op") || !when.has("value")) {
                return false;
            }
            return compareHighlightNum(num, when.path("op").asText(), when.path("value").asDouble());
        }
        return rule.matches(answer);
    }

    private static Double resolveHighlightComputed(
            String name, JsonNode answer, Function<String, JsonNode> lookup) {
        String n = name == null ? "" : name.trim();
        if ("BMI".equals(n)) {
            return calcBmiNum(lookup.apply("metric.HEIGHT"), firstNonEmpty(lookup.apply("metric.WEIGHT"), answer));
        }
        if ("目标BMI".equals(n)) {
            return calcBmiNum(lookup.apply("metric.HEIGHT"), answer);
        }
        if ("年龄".equals(n)) {
            return ageYearsFromBirthday(firstNonEmpty(lookup.apply("profile.birthday"), answer));
        }
        return null;
    }

    private static JsonNode firstNonEmpty(JsonNode a, JsonNode b) {
        if (!ArchiveFields.isEmpty(a)) {
            return a;
        }
        return b;
    }

    private static Double calcBmiNum(JsonNode heightCm, JsonNode weightKg) {
        Double h = numAnswer(heightCm);
        Double w = numAnswer(weightKg);
        if (h == null || w == null || h <= 0 || w <= 0) {
            return null;
        }
        double m = h / 100.0;
        double bmi = w / (m * m);
        return Double.isFinite(bmi) ? Math.round(bmi * 10.0) / 10.0 : null;
    }

    private static Double ageYearsFromBirthday(JsonNode raw) {
        if (ArchiveFields.isEmpty(raw)) {
            return null;
        }
        String s = raw.asText("").trim();
        if (s.length() < 10) {
            return null;
        }
        try {
            LocalDate b = LocalDate.parse(s.substring(0, 10));
            int age = (int) java.time.temporal.ChronoUnit.YEARS.between(b, LocalDate.now());
            return age >= 0 && age < 150 ? (double) age : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean compareHighlightNum(double num, String op, double thr) {
        return switch (op == null ? "" : op.trim()) {
            case "<" -> num < thr;
            case "<=", "≤" -> num <= thr;
            case ">" -> num > thr;
            case ">=", "≥" -> num >= thr;
            default -> false;
        };
    }

    private ArrayNode detectConflicts(
            String tenantId, String peopleId, ObjectNode prefill, ObjectNode answers) {
        ArrayNode conflicts = JsonUtils.mapper().createArrayNode();
        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode prefCell = prefill.get(e.getKey());
            if (prefCell == null || !prefCell.has("gmtModified")) {
                continue;
            }
            LocalDateTime prefAt;
            try {
                prefAt = LocalDateTime.parse(prefCell.path("gmtModified").asText());
            } catch (Exception ex) {
                continue;
            }
            Optional<FieldValue> current = peopleFieldService.read(tenantId, peopleId, e.getKey());
            if (current.isEmpty() || current.get().gmtModified() == null) {
                continue;
            }
            if (current.get().gmtModified().isAfter(prefAt)
                    && !jsonEquals(current.get().value(), prefCell.get("value"))) {
                ObjectNode c = JsonUtils.emptyObject();
                c.put("field", e.getKey());
                c.set("prefill", prefCell.get("value"));
                c.set("current", current.get().value());
                c.set("submitted", e.getValue());
                conflicts.add(c);
            }
        }
        return conflicts;
    }

    private ObjectNode diffChanges(ObjectNode prefill, ObjectNode answers) {
        ObjectNode changes = JsonUtils.emptyObject();
        Iterator<Map.Entry<String, JsonNode>> it = answers.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode oldVal = prefill.path(e.getKey()).get("value");
            if (!jsonEquals(oldVal, e.getValue())) {
                ObjectNode d = JsonUtils.emptyObject();
                d.set("from", oldVal == null ? JsonUtils.mapper().nullNode() : oldVal);
                d.set("to", e.getValue());
                changes.set(e.getKey(), d);
            }
        }
        return changes;
    }

    private QuestionnaireResponseView toView(QuestionnaireResponse row, boolean withModules) {
        QuestionnaireResponseView v = new QuestionnaireResponseView();
        v.setId(row.getId());
        v.setPeopleId(row.getPeopleId());
        v.setOrgId(row.getOrgId());
        v.setQuestionnaireCode(row.getQuestionnaireCode());
        v.setQuestionnaireVersion(row.getQuestionnaireVersion() == null ? 0 : row.getQuestionnaireVersion());
        v.setPurpose(row.getPurpose());
        v.setStatus(row.getStatus());
        v.setChannel(row.getChannel());
        v.setFilledByType(row.getFilledByType());
        v.setFilledById(row.getFilledById());
        v.setProgramCode(row.getProgramCode());
        v.setEnrollmentId(row.getEnrollmentId());
        v.setFollowupRecordId(row.getFollowupRecordId());
        ObjectNode answersNode = asObject(row.getAnswersJson());
        answersNode = healMaskedAnswers(row.getTenantId(), row.getPeopleId(), answersNode);
        v.setPrefill(JsonUtils.readTree(row.getPrefillJson() == null ? "{}" : row.getPrefillJson()));
        v.setAnswers(answersNode);
        v.setHighlights(JsonUtils.readTree(row.getHighlightsJson() == null ? "[]" : row.getHighlightsJson()));
        v.setCompleteness(JsonUtils.readTree(row.getCompletenessJson() == null ? "{}" : row.getCompletenessJson()));
        v.setChanges(JsonUtils.readTree(row.getChangesJson() == null ? "{}" : row.getChangesJson()));
        JsonNode snapshotNode = JsonUtils.readTree(row.getSnapshotJson() == null ? "null" : row.getSnapshotJson());
        if (snapshotNode != null && snapshotNode.isObject() && snapshotNode.path("answers").isObject()) {
            ObjectNode snapObj = (ObjectNode) snapshotNode.deepCopy();
            ObjectNode snapAnswers =
                    healMaskedAnswers(row.getTenantId(), row.getPeopleId(), (ObjectNode) snapObj.get("answers"));
            snapObj.set("answers", snapAnswers);
            v.setSnapshot(snapObj);
        } else {
            v.setSnapshot(snapshotNode);
        }
        v.setSubmittedAt(row.getSubmittedAt());
        QuestionnaireDef q = catalog.requireQuestionnaire(row.getQuestionnaireCode(), row.getQuestionnaireVersion());
        v.setTitle(q.title());
        if (withModules) {
            Set<String> filter = supplementFieldFilter(row);
            // 待补：用「预填 + 答案」判定 showIf，与页内可见题一致，避免把当前藏着的题塞进模块列表
            ObjectNode effectiveAnswers =
                    PURPOSE_SUPPLEMENT.equals(row.getPurpose())
                            ? mergePrefillValues(asObject(row.getPrefillJson()), answersNode)
                            : answersNode;
            Function<String, JsonNode> visibilityLookup = answersLookup(effectiveAnswers);
            List<QuestionnaireResponseView.ModuleView> modules = new ArrayList<>();
            for (QuestionnaireDef.ModuleRef ref : q.modules()) {
                if (filter != null && ref.showIf() != null && !ref.showIf().matches(visibilityLookup)) {
                    continue;
                }
                ModuleDef m = catalog.requireModule(ref.code(), ref.version());
                QuestionnaireResponseView.ModuleView mv = new QuestionnaireResponseView.ModuleView();
                mv.setCode(m.code());
                mv.setVersion(m.version());
                mv.setTitle(m.title());
                mv.setScript(m.script());
                if (ref.showIf() != null) {
                    mv.setShowIf(JsonUtils.mapper().valueToTree(showIfToMap(ref.showIf())));
                }
                List<QuestionnaireResponseView.ItemView> items = new ArrayList<>();
                for (ModuleItem it : m.items()) {
                    if (filter != null && !filter.contains(it.field())) {
                        continue;
                    }
                    if (filter != null && it.showIf() != null && !it.showIf().matches(visibilityLookup)) {
                        continue;
                    }
                    QuestionnaireResponseView.ItemView iv = new QuestionnaireResponseView.ItemView();
                    iv.setField(it.field());
                    iv.setLabel(it.label());
                    iv.setLevel(it.level());
                    iv.setSensitive(it.sensitive());
                    fieldCatalog.find(it.field()).ifPresent(def -> {
                        iv.setType(def.type().name());
                        iv.setUnit(def.unit());
                        iv.setOptions(def.options());
                        iv.setMin(def.min());
                        iv.setMax(def.max());
                        if (def.exclusive() != null && !def.exclusive().isEmpty()) {
                            iv.setExclusive(def.exclusive());
                        }
                    });
                    if (it.showIf() != null) {
                        iv.setShowIf(JsonUtils.mapper().valueToTree(showIfToMap(it.showIf())));
                    }
                    if (!it.highlights().isEmpty()) {
                        iv.setHighlights(JsonUtils.mapper().valueToTree(it.highlights()));
                    }
                    items.add(iv);
                }
                if (items.isEmpty()) {
                    continue;
                }
                mv.setItems(items);
                modules.add(mv);
            }
            v.setModules(modules);
        }
        return v;
    }

    private static Map<String, Object> showIfToMap(ShowIf s) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (s.all() != null) {
            List<Map<String, Object>> kids = new ArrayList<>();
            for (ShowIf c : s.all()) {
                kids.add(showIfToMap(c));
            }
            m.put("all", kids);
            return m;
        }
        if (s.any() != null) {
            List<Map<String, Object>> kids = new ArrayList<>();
            for (ShowIf c : s.any()) {
                kids.add(showIfToMap(c));
            }
            m.put("any", kids);
            return m;
        }
        if (s.field() != null) {
            m.put("field", s.field());
        }
        if (s.eq() != null) {
            m.put("eq", s.eq());
        }
        if (s.in() != null) {
            m.put("in", s.in());
        }
        if (s.notIn() != null) {
            m.put("notIn", s.notIn());
        }
        if (s.intersects() != null) {
            m.put("intersects", s.intersects());
        }
        if (s.ageGte() != null) {
            m.put("ageGte", s.ageGte());
        }
        return m;
    }

    private QuestionnaireResponse require(String id) {
        QuestionnaireResponse row = responseMapper.findById(id);
        if (row == null) {
            throw new BusinessException("作答不存在");
        }
        return row;
    }

    private static Function<String, JsonNode> answersLookup(ObjectNode answers) {
        return code -> answers.get(code);
    }

    /** 预填 value 铺底，answers 非空覆盖（待补可见性判定用）。 */
    private static ObjectNode mergePrefillValues(ObjectNode prefill, ObjectNode answers) {
        ObjectNode out = JsonUtils.emptyObject();
        if (prefill != null) {
            prefill.fields().forEachRemaining(e -> {
                JsonNode cell = e.getValue();
                if (cell != null && cell.isObject()) {
                    JsonNode value = cell.get("value");
                    if (!ArchiveFields.isEmpty(value)) {
                        out.set(e.getKey(), value.deepCopy());
                    }
                }
            });
        }
        if (answers != null) {
            answers.fields().forEachRemaining(e -> {
                if (!ArchiveFields.isEmpty(e.getValue())) {
                    out.set(e.getKey(), e.getValue().deepCopy());
                }
            });
        }
        return out;
    }

    private static ObjectNode asObject(String json) {
        JsonNode n = JsonUtils.readTree(json == null || json.isBlank() ? "{}" : json);
        return n instanceof ObjectNode o ? o : JsonUtils.emptyObject();
    }

    private static JsonNode textNode(String v) {
        return v == null || v.isBlank() ? null : JsonUtils.mapper().getNodeFactory().textNode(v);
    }

    private static String textOrNull(JsonNode n) {
        return n == null || n.isNull() || n.asText().isBlank() ? null : n.asText().trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static boolean jsonEquals(JsonNode a, JsonNode b) {
        if (a == null || a.isNull() || a.isMissingNode()) {
            return b == null || b.isNull() || b.isMissingNode() || ArchiveFields.isEmpty(b);
        }
        if (b == null || b.isNull() || b.isMissingNode()) {
            return ArchiveFields.isEmpty(a);
        }
        return Objects.equals(JsonUtils.toJson(a), JsonUtils.toJson(b));
    }

    private static boolean numbersEqual(JsonNode a, JsonNode b) {
        try {
            return new BigDecimal(a.asText()).compareTo(new BigDecimal(b.asText())) == 0;
        } catch (Exception e) {
            return jsonEquals(a, b);
        }
    }

    private static String unitOf(String metricType) {
        return switch (metricType) {
            case "HEIGHT", "WAIST", "HIP" -> "cm";
            case "WEIGHT" -> "kg";
            case "BODY_FAT" -> "%";
            case "HEART_RATE" -> "bpm";
            case "BLOOD_PRESSURE_SYS", "BLOOD_PRESSURE_DIA" -> "mmHg";
            case "BLOOD_GLUCOSE" -> "mmol/L";
            default -> null;
        };
    }

    private static void putGoalMetric(
            ObjectNode goalsJson, String metric, JsonNode target, JsonNode deadline, JsonNode baseline) {
        if (ArchiveFields.isEmpty(target) && ArchiveFields.isEmpty(deadline)) {
            return;
        }
        ObjectNode item = goalsJson.has(metric) && goalsJson.get(metric).isObject()
                ? (ObjectNode) goalsJson.get(metric)
                : goalsJson.putObject(metric);
        item.put("metric", metric);
        if (!ArchiveFields.isEmpty(baseline) && !item.has("baseline")) {
            item.set("baseline", baseline);
        }
        if (!ArchiveFields.isEmpty(target)) {
            item.set("target", target);
        }
        if (!ArchiveFields.isEmpty(deadline)) {
            item.set("deadline", deadline);
        }
    }

    /**
     * 体重目标：问卷存周期码（M3/M6…），写目标库时换算为 deadline 日期；兼容旧答案里的 ISO 日期。
     */
    private static void putWeightGoalMetric(
            ObjectNode goalsJson, JsonNode target, JsonNode horizonOrDate, JsonNode baseline) {
        if (ArchiveFields.isEmpty(target) && ArchiveFields.isEmpty(horizonOrDate)) {
            return;
        }
        String raw = textOrNull(horizonOrDate);
        LocalDate deadline = resolveWeightDeadline(raw);
        ObjectNode item = goalsJson.has("WEIGHT") && goalsJson.get("WEIGHT").isObject()
                ? (ObjectNode) goalsJson.get("WEIGHT")
                : goalsJson.putObject("WEIGHT");
        item.put("metric", "WEIGHT");
        if (!ArchiveFields.isEmpty(baseline) && !item.has("baseline")) {
            item.set("baseline", baseline);
        }
        if (!ArchiveFields.isEmpty(target)) {
            item.set("target", target);
        }
        if (StringUtils.hasText(raw)) {
            String code = raw.trim().toUpperCase(Locale.ROOT);
            if (code.startsWith("M") || "FLEXIBLE".equals(code)) {
                item.put("horizon", code);
            }
        }
        if (deadline != null) {
            item.put("deadline", deadline.toString());
        } else if (StringUtils.hasText(raw) && "FLEXIBLE".equalsIgnoreCase(raw.trim())) {
            item.remove("deadline");
        }
    }

    /** M1/M3/M6/M12 → 今天起算；已是 yyyy-MM-dd 则原样；FLEXIBLE / 空 → null。 */
    private static LocalDate resolveWeightDeadline(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String v = raw.trim();
        if (v.length() >= 10 && v.charAt(4) == '-' && v.charAt(7) == '-') {
            try {
                return LocalDate.parse(v.substring(0, 10));
            } catch (Exception ignored) {
                return null;
            }
        }
        return switch (v.toUpperCase(Locale.ROOT)) {
            case "M1" -> LocalDate.now().plusMonths(1);
            case "M3" -> LocalDate.now().plusMonths(3);
            case "M6" -> LocalDate.now().plusMonths(6);
            case "M12" -> LocalDate.now().plusMonths(12);
            case "FLEXIBLE" -> null;
            default -> null;
        };
    }

    private static void putIfPresent(ObjectNode obj, String key, JsonNode v) {
        if (!ArchiveFields.isEmpty(v)) {
            obj.set(key, v);
        }
    }

    private static boolean hasBlockHighlight(QuestionnaireResponse row) {
        if (!StringUtils.hasText(row.getHighlightsJson())) {
            return false;
        }
        JsonNode arr = JsonUtils.readTree(row.getHighlightsJson());
        if (arr == null || !arr.isArray()) {
            return false;
        }
        for (JsonNode h : arr) {
            if ("BLOCK".equalsIgnoreCase(h.path("severity").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private static Double numAnswer(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return null;
        }
        if (v.isNumber()) {
            return v.asDouble();
        }
        try {
            return Double.parseDouble(v.asText().trim());
        } catch (Exception e) {
            return null;
        }
    }
}
