package org.example.acceptance.delivery;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.ikasan.spec.component.endpoint.Producer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Public fixture only. Each receipt proves the bound setting, producer identity and actual message. */
@Component("receipt")
public final class ReceiptProducer implements Producer<List<File>> {
    private final String instance = UUID.randomUUID().toString();
    private final String marker;

    public ReceiptProducer(@Value("${acceptance.marker}") String marker) {
        this.marker = marker;
    }

    @Override
    public void invoke(List<File> files) {
        for (File file : files) {
            try {
                Path pending = Files.createTempFile(Path.of("receipts"), "pending-", ".tmp");
                Files.writeString(pending, marker + "\n" + instance + "\n" + Files.readString(file.toPath()));
                Files.delete(file.toPath());
                Files.move(pending, Path.of("receipts", file.getName()));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
