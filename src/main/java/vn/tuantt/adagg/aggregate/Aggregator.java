package vn.tuantt.adagg.aggregate;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import vn.tuantt.adagg.ingest.CsvHeader;
import vn.tuantt.adagg.ingest.InputFormatException;
import vn.tuantt.adagg.ingest.RecordParser;

/**
 * Reads the header of an input file, splits its data rows into one byte range per thread, aggregates the ranges in
 * parallel and merges the results in file order.
 *
 * <p>Each worker has its own map, so no locking is needed. If one worker fails, the others are interrupted, all of
 * them are waited for, and the first failure is thrown, so the caller never sees a partial result.
 */
public final class Aggregator {

    public static final int DEFAULT_BUFFER_SIZE = 1024 * 1024;

    private final int bufferSize;
    private final int threads;

    public Aggregator(int bufferSize, int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be at least 1: " + threads);
        }
        this.bufferSize = bufferSize;
        this.threads = threads;
    }

    public AggregationResult aggregate(Path input) throws IOException, InputFormatException {
        CsvHeader header = CsvHeader.read(input);
        try (FileChannel channel = FileChannel.open(input, StandardOpenOption.READ)) {
            List<ByteRange> ranges = FileChunker.split(channel, header.dataOffset(), channel.size(), threads);
            RecordParser parser = new RecordParser(header);
            return merge(processInParallel(channel, parser, ranges));
        }
    }

    private List<AggregationResult> processInParallel(FileChannel channel, RecordParser parser,
                                                      List<ByteRange> ranges) throws IOException {
        if (ranges.isEmpty()) {
            return List.of();
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(ranges.size())) {
            CompletionService<AggregationResult> completion = new ExecutorCompletionService<>(pool);
            List<Future<AggregationResult>> futures = new ArrayList<>();
            for (ByteRange range : ranges) {
                ChunkWorker worker = new ChunkWorker(channel, parser, bufferSize);
                futures.add(completion.submit(() -> worker.process(range.start(), range.end())));
            }
            for (int finished = 0; finished < futures.size(); finished++) {
                awaitNext(completion, pool);
            }
            List<AggregationResult> results = new ArrayList<>();
            for (Future<AggregationResult> future : futures) {
                results.add(future.resultNow());
            }
            return results;
        }
    }

    /**
     * Waits for the next worker to finish. On failure, interrupts the other workers and rethrows the cause.
     *
     * <p>Interrupting a worker that is reading closes the shared {@link FileChannel}, so the other workers then fail
     * with {@code ClosedChannelException}. Those errors are only side effects: failures are taken in completion order
     * and nobody is interrupted before the first one is taken, so the root cause is always the one reported.
     */
    private static void awaitNext(CompletionService<AggregationResult> completion, ExecutorService pool)
            throws IOException {
        try {
            completion.take().get();
        } catch (ExecutionException e) {
            pool.shutdownNow();
            throw asIoException(e.getCause());
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while aggregating");
        }
    }

    private static IOException asIoException(Throwable cause) {
        if (cause instanceof IOException ioException) {
            return ioException;
        }
        if (cause instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IOException(cause);
    }

    private static AggregationResult merge(List<AggregationResult> results) {
        Map<String, CampaignStats> campaigns = new HashMap<>();
        ParseStats parseStats = new ParseStats();
        for (AggregationResult result : results) {
            result.campaigns().forEach((campaignId, stats) -> campaigns.merge(campaignId, stats, CampaignStats::plus));
            parseStats.addAll(result.parseStats());
        }
        return new AggregationResult(campaigns, parseStats);
    }
}
