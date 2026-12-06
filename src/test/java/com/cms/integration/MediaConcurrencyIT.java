package com.cms.integration;

import com.cms.media.service.MediaLockService;
import com.cms.media.service.MediaReferencePort;
import com.cms.media.service.MediaService;
import com.cms.security.service.Authorities.CurrentUser;
import com.cms.support.AbstractEntryIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Serialises deletion and reference creation through the same advisory lock. The
 * reference attempt waits for the deleting transaction and then sees the asset as
 * missing, rather than committing a dangling reference.
 */
class MediaConcurrencyIT extends AbstractEntryIT {

    @Autowired
    private MediaLockService locks;

    @Autowired
    private MediaReferencePort references;

    @Autowired
    private MediaService media;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void aReferenceAttemptWaitsForDeletionAndCannotCommitADanglingReference() throws Exception {
        UUID asset = createMediaAsset();
        CurrentUser actor = new CurrentUser(UUID.randomUUID(), "actor@example.test", "Actor",
                null, null, null, 0, true, Set.of("media:manage"));
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch referenceStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> deleting = executor.submit(() -> transaction.executeWithoutResult(status -> {
                locks.lock(asset);
                locked.countDown();
                try {
                    assertThat(referenceStarted.await(5, TimeUnit.SECONDS)).isTrue();
                    media.delete(asset, false, actor);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }));

            Future<List<MediaReferencePort.AssetReference>> referencing =
                    executor.submit(() -> {
                        try {
                            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
                            referenceStarted.countDown();
                            return references.lockAndFindMissing(List.of(
                                    new MediaReferencePort.AssetReference(asset, "cover", "/cover")));
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(ex);
                        }
                    });

            deleting.get(10, TimeUnit.SECONDS);
            assertThat(referencing.get(10, TimeUnit.SECONDS))
                    .extracting(MediaReferencePort.AssetReference::assetId)
                    .containsExactly(asset);
            assertThat(jdbcTemplate.queryForObject(
                    "select deleted_at is not null from media_assets where id = ?", Boolean.class, asset))
                    .isTrue();
        } finally {
            executor.shutdownNow();
        }
    }
}
