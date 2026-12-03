package io.mateu.baton.controlplane.infra.in.ui.pages.apimcp;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SpecUploadTest {

    @Test
    void an_uploaded_file_is_decoded_from_its_data_uri() {
        var text = "openapi: 3.0.3\ninfo: {title: Ñandú}\n";
        var uri = "data:application/x-yaml;name=orders.yaml;base64,"
                + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));

        assertEquals(text, ApiMcpViewModel.decodeUpload(uri));
    }

    @Test
    void anything_else_is_taken_as_the_content_itself() {
        assertEquals("<definitions/>", ApiMcpViewModel.decodeUpload("<definitions/>"));
    }
}
