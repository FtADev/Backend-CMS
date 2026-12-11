package com.cms.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Entry write limits. The JSON size cap is checked before validation and persistence so
 * an oversized document never reaches PostgreSQL. Configure with
 * {@code cms.entries.max-data-bytes} (bound to {@code CMS_MAX_ENTRY_BYTES} in
 * application.yml, default 1 MiB; for example {@code 512KB}).
 */
@ConfigurationProperties(prefix = "cms.entries")
public record EntryProperties(DataSize maxDataBytes) {

    public EntryProperties {
        if (maxDataBytes == null) {
            maxDataBytes = DataSize.ofMegabytes(1);
        }
        if (maxDataBytes.isNegative() || maxDataBytes.toBytes() == 0) {
            throw new IllegalArgumentException("cms.entries.max-data-bytes must be greater than zero.");
        }
    }
}
