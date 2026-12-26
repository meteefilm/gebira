package io.github.meteefilm.gebira.attachment;

import java.util.Optional;

public interface FileUrlResolver {
    record Links(String urlbaseFile, String urlbaseFileThumbnail, String urlPathFile) {}
    record Output(String name, String url, String thumbnail) {}

    Optional<Links> resolve(String storedName, String docType);
    default FileUrlResolver requireConfigured() { return this; }
    default Output output(String storedName) {
        return resolve(storedName, null)
                .map(links -> new Output(storedName, links.urlbaseFile(), links.urlbaseFileThumbnail()))
                .orElse(new Output(null, null, null));
    }
}
