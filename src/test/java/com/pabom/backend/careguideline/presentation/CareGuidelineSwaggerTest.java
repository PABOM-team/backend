package com.pabom.backend.careguideline.presentation;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CareGuidelineSwaggerTest {
    @Autowired MockMvc mvc;

    @Test
    void documentsApi92MultipartContractAndAllResponses() throws Exception {
        String operation = "$.paths['/api/v1/admin/care-standards/import'].post";
        String responses = operation + ".responses";
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".requestBody.content['multipart/form-data']").exists())
                .andExpect(jsonPath(operation + ".requestBody.content['multipart/form-data'].schema.required",
                        hasItems("stages", "items", "standards", "stageThresholds", "descriptions")))
                .andExpect(jsonPath(operation + ".requestBody.content['multipart/form-data'].schema.properties.stages.format")
                        .value("binary"))
                .andExpect(jsonPath(operation + ".requestBody.content['multipart/form-data'].schema.properties.environments.format")
                        .value("binary"))
                .andExpect(jsonPath(operation + ".requestBody.content['multipart/form-data'].schema.required",
                        not(hasItem("environments"))))
                .andExpect(jsonPath(operation + ".parameters[*].name",
                        hasItems("versionLabel", "mode", "publish", "effectiveFrom")))
                .andExpect(jsonPath(responses, allOf(
                        hasKey("200"), hasKey("400"), hasKey("401"), hasKey("403"), hasKey("409"), hasKey("413"))))
                .andExpect(jsonPath(responses + "['200'].content['application/json'].examples['DRY_RUN 성공']"
                        + ".value.success.data.counts.environments").value(17))
                .andExpect(jsonPath(responses + "['400'].content['application/json'].examples.GUIDELINE_IMPORT_INVALID"
                        + ".value.error.details.errors[0].file").value("environments.csv"))
                .andExpect(jsonPath(operation + ".security[0].Authorization").isArray());
    }

    @Test
    void documentsEnvironmentOnlyMultipartAndAllResultExamples() throws Exception {
        String operation = "$.paths['/api/v1/admin/care-standards/environments/import'].post";
        String responses = operation + ".responses";
        String multipart = operation + ".requestBody.content['multipart/form-data'].schema";
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(multipart + ".required", contains("environments")))
                .andExpect(jsonPath(multipart + ".properties.keys()", contains("environments")))
                .andExpect(jsonPath(multipart + ".properties.environments.format").value("binary"))
                .andExpect(jsonPath(operation + ".parameters[*].name", containsInAnyOrder("versionLabel", "mode")))
                .andExpect(jsonPath(operation + ".parameters[*].required", everyItem(is(true))))
                .andExpect(jsonPath(operation + ".security[0].Authorization").isArray())
                .andExpect(jsonPath(responses, allOf(hasKey("200"), hasKey("400"), hasKey("401"),
                        hasKey("403"), hasKey("404"), hasKey("409"), hasKey("413"))))
                .andExpect(jsonPath(responses + "['200'].content['application/json'].examples.DRY_RUN"
                        + ".value.success.data.persisted").value(false))
                .andExpect(jsonPath(responses + "['200'].content['application/json'].examples.COMMIT"
                        + ".value.success.data.environmentsCount").value(17))
                .andExpect(jsonPath(responses + "['404'].content['application/json'].examples.GUIDELINE_VERSION_NOT_FOUND"
                        + ".value.error.code").value("GUIDELINE_VERSION_NOT_FOUND"))
                .andExpect(jsonPath(responses + "['409'].content['application/json'].examples.GUIDELINE_VERSION_NOT_PUBLISHED"
                        + ".value.error.code").value("GUIDELINE_VERSION_NOT_PUBLISHED"))
                .andExpect(jsonPath(responses + "['409'].content['application/json'].examples.ENVIRONMENT_STANDARDS_ALREADY_IMPORTED"
                        + ".value.error.code").value("ENVIRONMENT_STANDARDS_ALREADY_IMPORTED"));
    }
}
