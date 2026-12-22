package io.saasforge.app.metadatachange.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionDetail;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.time.Instant;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MetadataRevisionController.class, properties = {"saasforge.auth.token-secret=metadata-version-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
class MetadataRevisionWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean MetadataRevisionReader reader;
    @MockitoBean MetadataResourceRegistry registry;
    @Test void idsAndVersionsStayStringsAndScopeComesFromSession() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "CONFIG", "one");
        when(reader.getDetail(any(), eq(identity), eq(2102946655291572226L))).thenReturn(new MetadataRevisionDetail(new MetadataRevision(2102946655291572226L, identity, 9007199254740993L, null, MetadataOperation.DELETE, null, null, 1001L, 1L, 1L, Instant.now(), null, null, String.valueOf(2102946655291572226L), null), 2102946655291572226L));
        when(registry.schema("CONFIG")).thenReturn(mock(MetadataResourceSchema.class));
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions/2102946655291572226").param("metadataScope", "APP").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value("2102946655291572226"))
                .andExpect(jsonPath("$.data.versionNo").value("9007199254740993"))
                .andExpect(jsonPath("$.data.current").value(true)).andExpect(jsonPath("$.data.canRestore").value(false));
        verify(reader).getDetail(any(), eq(identity), eq(2102946655291572226L));
    }
    @Test void latestContentIsCurrentAndOnlyHistoricalContentCanRestore() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "CONFIG", "one");
        var snapshot = new io.saasforge.metadatachange.core.MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", java.util.Set.of("mode"));
        var current = new MetadataRevision(202L, identity, 2, 101L, MetadataOperation.UPDATE, snapshot, null, 1001L, 1L, 1L, Instant.now(), null, null, String.valueOf(202L), null);
        var history = new MetadataRevision(101L, identity, 1, null, MetadataOperation.CREATE, snapshot, null, 1001L, 1L, 1L, Instant.now(), null, null, String.valueOf(101L), null);
        var schema = mock(MetadataResourceSchema.class);
        when(schema.canRestore(1)).thenReturn(true);
        when(registry.schema("CONFIG")).thenReturn(schema);
        when(reader.list(any(), eq(identity), eq(1), eq(20))).thenReturn(new io.saasforge.metadatachange.core.MetadataRevisionPage(java.util.List.of(current, history), 2, current.id()));
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions").param("metadataScope", "APP").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].current").value(true))
                .andExpect(jsonPath("$.data.items[0].canRestore").value(false))
                .andExpect(jsonPath("$.data.items[1].current").value(false))
                .andExpect(jsonPath("$.data.items[1].canRestore").value(true));
    }
    @Test void olderPageAndDeletedPredecessorKeepTheirHistoricalIdentity() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "CONFIG", "one");
        var snapshot = new io.saasforge.metadatachange.core.MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", java.util.Set.of("mode"));
        var deleted = new MetadataRevision(202L, identity, 2, 101L, MetadataOperation.DELETE, null, null, 1001L, 1L, 1L, Instant.now(), null, null, String.valueOf(202L), null);
        var history = new MetadataRevision(101L, identity, 1, null, MetadataOperation.CREATE, snapshot, null, 1001L, 1L, 1L, Instant.now(), null, null, String.valueOf(101L), null);
        var schema = mock(MetadataResourceSchema.class);
        when(schema.canRestore(1)).thenReturn(true);
        when(registry.schema("CONFIG")).thenReturn(schema);
        when(reader.list(any(), eq(identity), eq(2), eq(1))).thenReturn(new io.saasforge.metadatachange.core.MetadataRevisionPage(java.util.List.of(history), 2, deleted.id()));
        when(reader.getDetail(any(), eq(identity), eq(101L))).thenReturn(new MetadataRevisionDetail(history, deleted.id()));
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions").param("metadataScope", "APP").param("pageNo", "2").param("pageSize", "1").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].current").value(false))
                .andExpect(jsonPath("$.data.items[0].canRestore").value(true));
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions/101").param("metadataScope", "APP").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.current").value(false))
                .andExpect(jsonPath("$.data.canRestore").value(true)).andExpect(jsonPath("$.data.snapshot.canonicalJson").value("{\"mode\":\"LOCAL\"}"));
        org.mockito.Mockito.verify(reader, org.mockito.Mockito.never()).list(any(), eq(identity), eq(1), eq(1));
        org.mockito.Mockito.verify(reader, org.mockito.Mockito.never()).get(any(), eq(identity), eq(101L));
    }
    @Test void nativeLifecyclePublicationAndContentRevisionRemainDistinct() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "REPORT", "sales");
        var snapshot = new io.saasforge.metadatachange.core.MetadataSnapshotCodec().encode(1, "{\"title\":\"Sales\"}", java.util.Set.of("title"));
        var nativeProvider = mock(io.saasforge.metadatachange.port.MetadataVersionProvider.class);
        when(registry.nativeProvider("REPORT")).thenReturn(java.util.Optional.of(nativeProvider));
        var draft = new MetadataRevision(202L, identity, 2, null, null, snapshot, null, 1001L, null, null,
                Instant.EPOCH, "DRAFT", false, "202:3:digest", "REPORT_NATIVE_RESTORE_UNSUPPORTED");
        var published = new MetadataRevision(101L, identity, 1, null, null, snapshot, null, 1002L, null, null,
                Instant.EPOCH, "PUBLISHED", true, "101:1:digest", "REPORT_NATIVE_RESTORE_UNSUPPORTED");
        when(reader.list(any(), eq(identity), eq(1), eq(20)))
                .thenReturn(new io.saasforge.metadatachange.core.MetadataRevisionPage(java.util.List.of(draft, published), 2, draft.id()));
        mockMvc.perform(get("/api/v1/metadata-changes/REPORT/sales/versions").param("metadataScope", "APP").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("202"))
                .andExpect(jsonPath("$.data.items[0].current").value(true))
                .andExpect(jsonPath("$.data.items[0].lifecycle").value("DRAFT"))
                .andExpect(jsonPath("$.data.items[0].effective").value(false))
                .andExpect(jsonPath("$.data.items[0].contentRevision").value("202:3:digest"))
                .andExpect(jsonPath("$.data.items[0].operation").doesNotExist())
                .andExpect(jsonPath("$.data.items[0].entryTenantId").doesNotExist())
                .andExpect(jsonPath("$.data.items[1].current").value(false))
                .andExpect(jsonPath("$.data.items[1].effective").value(true))
                .andExpect(jsonPath("$.data.items[1].canRestore").value(false))
                .andExpect(jsonPath("$.data.items[1].restoreUnavailableReason").value("REPORT_NATIVE_RESTORE_UNSUPPORTED"));
    }
    @Test void privateIdentityUsesBothTrustedSessionCoordinatesDespiteClientOverrides() throws Exception {
        var identity = new MetadataIdentity(MetadataScope.TENANT, 1L, 1L, "CONFIG", "one");
        var revision = new MetadataRevision(202L, identity, 2, null, MetadataOperation.DELETE, null, null,
                1001L, 1L, 1L, Instant.EPOCH, null, null, "202", null);
        when(reader.list(any(), eq(identity), eq(1), eq(20)))
                .thenReturn(new io.saasforge.metadatachange.core.MetadataRevisionPage(java.util.List.of(revision), 1, revision.id()));
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions").param("metadataScope", "TENANT")
                        .param("appId", "999").param("tenantId", "888").header("Authorization", bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].identity.scope").value("TENANT"))
                .andExpect(jsonPath("$.data.items[0].identity.appId").value("1"))
                .andExpect(jsonPath("$.data.items[0].identity.tenantId").value("1"));
    }

    @Test void customerCannotReadMetadataVersions() throws Exception {
        mockMvc.perform(get("/api/v1/metadata-changes/CONFIG/one/versions").param("metadataScope", "APP").header("Authorization", bearer(customerContext()))).andExpect(status().isForbidden());
    }
}
