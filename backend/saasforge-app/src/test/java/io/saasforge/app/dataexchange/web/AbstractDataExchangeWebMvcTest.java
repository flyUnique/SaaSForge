package io.saasforge.app.dataexchange.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.job.DataExchangeJobQueryService;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.query.ExchangeQuerySchemaInferenceService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateAccessService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.file.application.FileApplicationService;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WebMvcTest(
        controllers = {
                DataSourceController.class,
                ExchangeQueryController.class,
                ExchangeTemplateController.class,
                DataExchangeJobController.class
        },
        properties = {
                "saasforge.auth.token-secret=data-exchange-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
abstract class AbstractDataExchangeWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    protected FileApplicationService fileApplicationService;
    @MockitoBean
    protected DataSourceApplicationService dataSourceApplicationService;
    @MockitoBean
    protected DataSourceConfigurationRevisionService configurationRevisionService;
    @MockitoBean
    protected ExchangeQueryApplicationService queryApplicationService;
    @MockitoBean
    protected io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService publishedQueryReadService;
    @MockitoBean
    protected ExchangeQueryPreviewService queryPreviewService;
    @MockitoBean
    protected ExchangeQuerySchemaInferenceService querySchemaInferenceService;
    @MockitoBean
    protected ExchangeTemplateApplicationService templateApplicationService;
    @MockitoBean
    protected ExchangeTemplateAccessService templateAccessService;
    @MockitoBean
    protected ExchangeApprovalService approvalService;
    @MockitoBean
    protected DataExchangeExportApplicationService exportApplicationService;
    @MockitoBean
    protected DataExchangeImportApplicationService importApplicationService;
    @MockitoBean
    protected DataExchangeJobQueryService jobQueryService;
}
