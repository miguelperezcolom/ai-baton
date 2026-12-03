package io.mateu.baton.controlplane.infra.out.apispec;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Fetches an API description, with errors worded for the operator who asked for it. */
class SpecFetcher {

    private final HttpClient http = HttpClient.newBuilder()
            // HTTP/1.1: an h2c upgrade on plain http makes some servers (old IIS among them) hang up.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    String fetch(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(
                    "There is no document to read: give its URL, paste it or upload it.");
        }
        try {
            var response = http.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalArgumentException(
                        "The document answered HTTP " + response.statusCode() + ": " + url);
            }
            return response.body();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("Interrupted while fetching " + url, e);
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Could not fetch the document at " + url + ": " + e.getMessage(), e);
        }
    }
}
