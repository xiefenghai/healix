package com.healix.core.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.common.exception.BusinessException;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.core.identity.mapper.StaffOrgBindingMapper;
import com.healix.core.media.domain.MediaFile;
import com.healix.core.media.mapper.MediaFileMapper;
import com.healix.core.patientcard.mapper.AccountPatientMapper;
import com.qcloud.cos.COS;
import com.qcloud.cos.model.CannedAccessControlList;
import com.qcloud.cos.model.PutObjectRequest;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class MediaStorageTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0};
    private static final byte[] PDF = "%PDF-1.7 xxxxx".getBytes(StandardCharsets.US_ASCII);
    private static final String KEY = MediaObjectKeys.build("test", "o1", "p1", MediaBizType.CHAT_IMAGE, YearMonth.of(2026, 12), "png");

    @TempDir
    Path dir;

    private final MediaFileMapper mapper = mock(MediaFileMapper.class);

    private static MediaStorageProperties cosProps(String prefix, boolean filled) {
        MediaStorageProperties p = new MediaStorageProperties();
        p.setType("cos");
        p.getCos().setKeyPrefix(prefix);
        if (filled) {
            p.getCos().setSecretId("fake-id");
            p.getCos().setSecretKey("fake-key");
            p.getCos().setBucket("demo-1250000000");
        }
        return p;
    }

    private static MediaFile file(String type, String bucket, String key) {
        MediaFile f = new MediaFile();
        f.setId("f1");
        f.setTenantId("t1");
        f.setOrgId("o1");
        f.setPeopleId("p1");
        f.setStorageType(type);
        f.setBucket(bucket);
        f.setObjectKey(key);
        f.setMimeType("image/png");
        f.setOriginalName("a.png");
        f.setUploaderType("STAFF");
        return f;
    }

    @Test
    void objectKeyFollowsLayoutAndRejectsOtherEnv() {
        assertTrue(KEY.matches("test/org/o1/patient/p1/chat_image/202612/[0-9a-f]{32}\\.png"));
        assertThrows(BusinessException.class, () -> MediaObjectKeys.require("prod", KEY));
        assertThrows(BusinessException.class, () -> MediaObjectKeys.require("test", "test/../prod/x.png"));
        assertThrows(IllegalStateException.class, () -> MediaObjectKeys.requirePrefix("staging"));
    }

    @Test
    void configFallsBackOnlyForDev() {
        assertInstanceOf(LocalMediaStorageService.class, MediaStorageConfig.create(new MediaStorageProperties(), false));
        assertInstanceOf(LocalMediaStorageService.class, MediaStorageConfig.create(cosProps("dev", false), false));
        assertThrows(IllegalStateException.class, () -> MediaStorageConfig.create(cosProps("test", false), false));
        assertThrows(IllegalStateException.class, () -> MediaStorageConfig.create(cosProps("prod", false), true));
        assertThrows(IllegalStateException.class, () -> MediaStorageConfig.create(cosProps("dev", true), true));
    }

    @Test
    void cosUploadsPrivateAndStaysInOwnBucket() {
        COS client = mock(COS.class);
        TencentCosMediaStorageService cos = new TencentCosMediaStorageService(client, "b-test", "test");
        cos.put(KEY, new ByteArrayInputStream(PNG), PNG.length, "image/png", "inline");
        ArgumentCaptor<PutObjectRequest> req = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(client).putObject(req.capture());
        assertEquals(CannedAccessControlList.Private, req.getValue().getCannedAcl());
        assertEquals("b-test", req.getValue().getBucketName());

        assertThrows(BusinessException.class, () -> cos.accessUrl(file("cos", "b-prod", KEY), Duration.ofMinutes(15), "b"));
        assertThrows(BusinessException.class, () -> cos.read(file("cos", "b-test", KEY.replace("test/", "prod/"))));
    }

    @Test
    void cosPresignsHttpsUrl() {
        try (TencentCosMediaStorageService cos = TencentCosMediaStorageService.create(cosProps("test", true).getCos())) {
            MediaStorageService.AccessUrl u = cos.accessUrl(file("cos", "demo-1250000000", KEY), Duration.ofSeconds(900), "b");
            assertFalse(u.authRequired());
            assertTrue(u.url().startsWith("https://demo-1250000000.cos.ap-shanghai.myqcloud.com/test/org/o1/"));
            assertTrue(u.url().contains("q-signature="));
        }
    }

    @Test
    void cosPresignsWithCustomDomain() {
        MediaStorageProperties.Cos cfg = cosProps("test", true).getCos();
        cfg.setCustomDomain("https://media.example.com/");
        try (TencentCosMediaStorageService cos = TencentCosMediaStorageService.create(cfg)) {
            String url = cos.accessUrl(file("cos", "demo-1250000000", KEY), Duration.ofSeconds(900), "b").url();
            assertTrue(url.startsWith("https://media.example.com/test/org/o1/"));
            assertTrue(url.contains("q-signature="));
        }
        assertNull(TencentCosMediaStorageService.parseDomain(""));
        assertEquals("media.example.com", TencentCosMediaStorageService.parseDomain("media.example.com"));
        assertThrows(IllegalStateException.class, () -> TencentCosMediaStorageService.parseDomain("http://media.example.com"));
        assertThrows(IllegalStateException.class, () -> TencentCosMediaStorageService.parseDomain("https://media.example.com/a"));
    }

    @Test
    void whitelistChecksContent() {
        assertEquals(MediaFormat.PNG, MediaFormat.detect(PNG, "a.PNG", "image/png"));
        assertEquals(MediaFormat.PNG, MediaFormat.detect(PNG, "a.jpg", "image/jpeg"));
        assertEquals(MediaFormat.PDF, MediaFormat.detect(PDF, "r.pdf", ""));
        assertEquals(MediaFormat.MP4, MediaFormat.detect("\0\0\0\u0018ftypisom0000".getBytes(StandardCharsets.US_ASCII), "v.mp4", "video/mp4"));
        assertThrows(BusinessException.class, () -> MediaFormat.detect("<html></html>".getBytes(), "a.png", "image/png"));
        assertThrows(BusinessException.class, () -> MediaFormat.detect(PNG, "a.exe", "image/png"));
        assertThrows(BusinessException.class, () -> MediaFormat.detect(PNG, "a.png", "text/html"));
        assertThrows(BusinessException.class, () -> MediaFormat.detect(PDF, "a.png", "image/png"));
        assertThrows(BusinessException.class, () -> MediaFormat.detect("\0\0\0\u0018ftypheic0000".getBytes(StandardCharsets.US_ASCII), "v.mp4", "video/mp4"));
    }

    private MediaFileService localService() {
        return new MediaFileService(new LocalMediaStorageService(dir.toString(), "dev"), mapper, new MediaStorageProperties());
    }

    private static MediaFileService.Upload upload(byte[] body, String name, long size, String biz) {
        return new MediaFileService.Upload("t1", "o1", "p1", biz, "STAFF", "s1", name, null, size, () -> new ByteArrayInputStream(body));
    }

    @Test
    void storeEnforcesLimitsAndIssuesUrl() {
        MediaFileService svc = localService();
        long mb = 1024 * 1024;
        assertThrows(BusinessException.class, () -> svc.store(upload(PNG, "a.png", 10 * mb + 1, null)));
        assertThrows(BusinessException.class, () -> svc.store(upload(PDF, "a.pdf", 20 * mb + 1, null)));
        assertThrows(BusinessException.class, () -> svc.store(upload(PDF, "a.pdf", 51 * mb, null)));
        assertThrows(BusinessException.class, () -> svc.store(upload(PDF, "a.pdf", PDF.length, "CHAT_IMAGE")));

        MediaFile f = svc.store(upload(PDF, "../../报告 1.pdf", PDF.length, null));
        assertEquals("CHAT_FILE", f.getBizType());
        assertEquals("报告 1.pdf", f.getOriginalName());
        assertEquals(PDF.length, svc.read(f).body().length);
        MediaFileDto dto = svc.issue(f, "b");
        assertEquals(900L, dto.getExpiresIn());
        assertTrue(dto.isAuthRequired());

        when(mapper.listByIds(any())).thenReturn(List.of(file("cos", "b", KEY)));
        assertNull(svc.issueAll("t1", List.of("f1"), "b").get("f1").getUrl());
        assertTrue(svc.issueAll("t2", List.of("f1"), "b").isEmpty());
    }

    @Test
    void accessIsCheckedBeforeIssuing() {
        MediaFileService svc = localService();
        MediaFile f = svc.store(upload(PNG, "a.png", PNG.length, null));
        when(mapper.findById(f.getId())).thenReturn(f);
        StaffOrgBindingMapper bindings = mock(StaffOrgBindingMapper.class);
        AccountPatientMapper accounts = mock(AccountPatientMapper.class);
        CareChatFacade chat = mock(CareChatFacade.class);
        MediaAccessService access = new MediaAccessService(svc, mock(ArchiveAccessService.class), bindings, accounts, chat);

        var staff = new MediaAccessService.Staff("t1", "o1", "s1", false);
        assertThrows(BusinessException.class, () -> access.urlForStaff(staff, f.getId()));
        when(bindings.countBinding("s1", "o1")).thenReturn(1);
        assertEquals(f.getId(), access.urlForStaff(staff, f.getId()).getFileId());
        assertThrows(BusinessException.class,
                () -> access.urlForStaff(new MediaAccessService.Staff("t1", "o2", "s1", true), f.getId()));
        assertThrows(BusinessException.class,
                () -> access.urlForStaff(new MediaAccessService.Staff("t2", "o1", "s1", true), f.getId()));

        assertThrows(BusinessException.class, () -> access.urlForPatient("t1", "a1", f.getId()));
        when(accounts.findByAccountAndPeople("a1", "p1")).thenReturn(new com.healix.core.patientcard.domain.AccountPatient());
        assertThrows(BusinessException.class, () -> access.urlForPatient("t1", "a1", f.getId()));
        when(chat.isMediaDelivered(f)).thenReturn(true);
        assertTrue(access.urlForPatient("t1", "a1", f.getId()).getUrl().startsWith("/api/c/"));
    }
}
