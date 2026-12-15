package org.libprunus.document.text;

import java.io.IOException;
import org.libprunus.document.DocumentRefusal;
import org.libprunus.file.TextFileDecoding;

public final class TextDecoding {
    private TextDecoding() {}

    public static TextDecodeResult decode(TextDecodeRequest request) throws IOException {
        var result = decide(request);
        if (result instanceof TextDecodeResult.Refused refused) {
            DocumentRefusal.refuse(refused.reason(), DocumentRefusal.Stage.TEXT_DECODING);
        }
        return result;
    }

    static TextDecodeResult decide(TextDecodeRequest request) throws IOException {
        var decoded = TextFileDecoding.decode(
                request.input(), request.maximumInputBytes(), request.maximumCharacters(), request.cancelled());
        return switch (decoded) {
            case TextFileDecoding.Decoded text -> new TextDecodeResult.Decoded(text.text());
            case TextFileDecoding.Problem problem ->
                switch (problem) {
                    case INPUT_LIMIT -> new TextDecodeResult.Refused(TextDecodeResult.Reason.INPUT_LIMIT);
                    case INVALID_ENCODING -> new TextDecodeResult.Refused(TextDecodeResult.Reason.INVALID_ENCODING);
                    case CHARACTER_LIMIT -> new TextDecodeResult.Refused(TextDecodeResult.Reason.CHARACTER_LIMIT);
                    case CANCELLED -> new TextDecodeResult.Cancelled();
                };
        };
    }
}
