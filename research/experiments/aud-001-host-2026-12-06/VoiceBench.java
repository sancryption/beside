import com.beside.core.safety.VoiceControlKt;
import com.beside.core.safety.VoiceFeedback;
import com.k2fsa.sherpa.onnx.*;
import java.nio.file.*;
import java.util.*;

public class VoiceBench {
    private static long ms(long start) { return (System.nanoTime() - start) / 1_000_000L; }

    private static EndpointRule rule(boolean speech, float trailing, float duration) {
        return EndpointRule.builder().setMustContainNonSilence(speech)
            .setMinTrailingSilence(trailing).setMinUtteranceLength(duration).build();
    }

    private static OnlineRecognizer recognizer(Path model, String modelType) {
        var transducer = OnlineTransducerModelConfig.builder()
            .setEncoder(model.resolve("encoder-epoch-99-avg-1.int8.onnx").toString())
            .setDecoder(model.resolve("decoder-epoch-99-avg-1.int8.onnx").toString())
            .setJoiner(model.resolve("joiner-epoch-99-avg-1.int8.onnx").toString()).build();
        var config = OnlineModelConfig.builder().setTransducer(transducer)
            .setTokens(model.resolve("tokens.txt").toString()).setModelType(modelType).setNumThreads(1).setDebug(false).build();
        var endpoint = EndpointConfig.builder().setRule1(rule(false, 3.5f, 0))
            .setRule2(rule(true, .85f, 0)).setRule3(rule(false, 0, 9)).build();
        return new OnlineRecognizer(OnlineRecognizerConfig.builder().setOnlineModelConfig(config)
            .setEndpointConfig(endpoint).setEnableEndpoint(true).build());
    }

    private static OfflineTts synthesizer(Path model, boolean kitten) {
        if (kitten) {
            var config = OfflineTtsKittenModelConfig.builder()
                .setModel(model.resolve("model.fp16.onnx").toString())
                .setVoices(model.resolve("voices.bin").toString())
                .setTokens(model.resolve("tokens.txt").toString())
                .setLexicon(model.resolve("lexicon-en-us.txt").toString()).build();
            return new OfflineTts(OfflineTtsConfig.builder().setModel(OfflineTtsModelConfig.builder()
                .setKitten(config).setNumThreads(2).build()).setMaxNumSentences(1).build());
        }
        var kokoro = OfflineTtsKokoroModelConfig.builder()
            .setModel(model.resolve("model.int8.onnx").toString())
            .setVoices(model.resolve("voices.bin").toString())
            .setTokens(model.resolve("tokens.txt").toString())
            .setLexicon(model.resolve("lexicon-us-en.txt") + "," + model.resolve("lexicon-zh.txt"))
            .build();
        return new OfflineTts(OfflineTtsConfig.builder().setModel(OfflineTtsModelConfig.builder()
            .setKokoro(kokoro).setNumThreads(2).build()).setMaxNumSentences(1).build());
    }

    private static void decode(Path models, Path fixtureRoot, int leadMs, String modelType) throws Exception {
        long start = System.nanoTime();
        var engine = recognizer(models, modelType);
        System.out.println("asr_init_ms\t" + ms(start));
        System.out.println("fixture\tdecode_ms\tfirst_partial_ms\tfirst_partial_audio_ms\t"
            + "endpoint_audio_ms\tprocessed_audio_ms\tendpoint\tcommand\ttranscript");
        try (var files = Files.list(fixtureRoot)) {
            for (Path fixture : files.filter(p -> p.toString().endsWith(".wav")).sorted().toList()) {
                var wave = new WaveReader(fixture.toString());
                if (wave.getSampleRate() != 16000) throw new IllegalArgumentException(fixture.toString());
                var data = wave.getSamples();
                int lead = leadMs * 16;
                var padded = new float[lead + data.length + 4 * 16000];
                System.arraycopy(data, 0, padded, lead, data.length);
                var stream = engine.createStream();
                int frames = 0;
                long partial = -1;
                int partialFrame = -1;
                boolean endpoint = false;
                String transcript = "";
                long time = System.nanoTime();
                try {
                    while (frames < padded.length && frames < 9 * 16000) {
                        int end = Math.min(frames + 320, padded.length);
                        stream.acceptWaveform(Arrays.copyOfRange(padded, frames, end), 16000);
                        frames = end;
                        while (engine.isReady(stream)) engine.decode(stream);
                        transcript = engine.getResult(stream).getText().strip();
                        if (partial < 0 && !transcript.isEmpty()) { partial = ms(time); partialFrame = frames; }
                        if (engine.isEndpoint(stream)) { endpoint = true; break; }
                    }
                    if (!endpoint || frames >= 9 * 16000) transcript = "";
                    long elapsed = ms(time);
                    String command = VoiceControlKt.interpretSpeech(List.of(transcript)).name();
                    System.out.printf(Locale.ROOT, "%s\t%d\t%d\t%d\t%d\t%d\t%s\t%s\t%s%n",
                        fixture.getFileName(), elapsed, partial, partialFrame < 0 ? -1 : partialFrame / 16,
                        endpoint ? frames / 16 : -1, frames / 16, endpoint, command, transcript);
                } finally { stream.release(); }
            }
        } finally { engine.release(); }
    }

    private static void synthesize(Path models, Path output, boolean kitten, int repeats) throws Exception {
        Files.createDirectories(output);
        long start = System.nanoTime();
        var engine = synthesizer(models, kitten);
        int speaker = kitten ? 0 : 2;
        System.out.println("tts_init_ms\t" + ms(start));
        System.out.println("message\trepeat\tfirst_pcm_ms\ttotal_ms\tpcm_ms\tchunks\trtf\treturned_frames\tcallback_frames");
        try {
            for (int repeat = 1; repeat <= repeats; repeat++) {
                for (var text : VoiceFeedback.values()) {
                    long time = System.nanoTime();
                    long[] first = {-1};
                    int[] chunks = {0};
                    int[] frames = {0};
                    var reply = kitten ? engine.generate(text.getSpeech(), speaker, 1f) :
                        engine.generateWithCallback(text.getSpeech(), speaker, 1f, (OfflineTtsCallback) pcm -> {
                        if (pcm.length > 0 && chunks[0]++ == 0) first[0] = ms(time);
                        frames[0] += pcm.length;
                        return 1;
                    });
                    long elapsed = ms(time);
                    double audioMs = reply.getSamples().length * 1000.0 / reply.getSampleRate();
                    if (kitten) {
                        first[0] = elapsed;
                        chunks[0] = 1;
                        frames[0] = reply.getSamples().length;
                    }
                    if (first[0] < 0 || audioMs <= 0) throw new IllegalStateException(text.name());
                    System.out.printf(Locale.ROOT, "%s\t%d\t%d\t%d\t%.2f\t%d\t%.5f\t%d\t%d%n",
                        text, repeat, first[0], elapsed, audioMs, chunks[0], elapsed / audioMs,
                        reply.getSamples().length, frames[0]);
                    if (repeat == 1 && !reply.save(output.resolve(text.name() + ".wav").toString()))
                        throw new IllegalStateException("Could not save generated fixture " + text);
                }
            }
            if (kitten) return;
            int[] abortCallbacks = {0};
            long cancel = System.nanoTime();
            var aborted = engine.generateWithCallback(VoiceFeedback.HELP.getSpeech(), speaker, 1f,
                (OfflineTtsCallback) pcm -> { abortCallbacks[0]++; return 0; });
            System.out.printf(Locale.ROOT, "callback_abort\t%d\t%d\t%d%n", abortCallbacks[0],
                ms(cancel), aborted.getSamples().length);
        } finally { engine.release(); }
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("asr")) decode(Path.of(args[1]), Path.of(args[2]), Integer.parseInt(args[3]), args[4]);
        else if (args[0].equals("tts") || args[0].equals("kitten"))
            synthesize(Path.of(args[1]), Path.of(args[2]), args[0].equals("kitten"),
                args.length > 3 ? Integer.parseInt(args[3]) : 1);
        else throw new IllegalArgumentException(args[0]);
    }
}
