package ru.home.skazhi;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

/** One Russian Zipformer per service. Load, decode and release on the same worker. */
final class Asr implements AutoCloseable {
    private final OfflineRecognizer engine;

    Asr(AssetManager assets) {
        OfflineTransducerModelConfig transducer = new OfflineTransducerModelConfig();
        transducer.setEncoder("encoder.int8.onnx");
        transducer.setDecoder("decoder.onnx");
        transducer.setJoiner("joiner.int8.onnx");
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        OfflineModelConfig model = config.getModelConfig();
        model.setTransducer(transducer);
        model.setTokens("tokens.txt");
        model.setNumThreads(1);
        model.setProvider("cpu");
        engine = new OfflineRecognizer(assets, config);
    }

    /** Decode one complete utterance after closing the microphone. */
    String recognize(byte[] pcm) {
        if (pcm.length == 0) return "";
        float[] samples = new float[pcm.length / 2];
        for (int i = 0; i < samples.length; i++) {
            int value = (pcm[2 * i] & 255) | (pcm[2 * i + 1] << 8);
            samples[i] = value / 32768f;
        }
        OfflineStream stream = engine.createStream();
        try {
            stream.acceptWaveform(samples, Recorder.RATE);
            engine.decode(stream);
            return engine.getResult(stream).getText().trim();
        } finally {
            stream.release();
        }
    }

    @Override public void close() { engine.release(); }
}
