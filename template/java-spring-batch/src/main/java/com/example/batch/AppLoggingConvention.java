package com.example.batch;

import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.annotation.MaxMessageLength;
import org.libprunus.core.log.annotation.MethodLoggingProfile;
import org.libprunus.core.log.annotation.ToStringProfile;
import org.libprunus.core.log.runtime.LogLevel;

/**
 * libprunus logging annotations — usage at a glance.
 *
 * <ul>
 *   <li>{@code @MethodLoggingProfile} — weaves entry/exit logging into the public instance methods
 *       of matched classes. Match with {@code includePackages} + {@code includeClassSuffixes};
 *       tune {@code entryLevel}/{@code exitLevel}; attach extractor fields via {@code fields}.
 *       Repeatable — one per layer.
 *   <li>{@code @ToStringProfile} — rewrites matched classes' {@code toString()} into a safe,
 *       structural rendering. Same {@code includePackages}/{@code includeClassSuffixes} matching.
 *       Repeatable.
 *   <li>{@code @MethodLoggingField("id")} — a {@code public static} no-arg method whose return
 *       value rides on each ENTER line under key {@code id}; name it in a profile's {@code fields}.
 *   <li>{@code @MaxMessageLength(n)} — caps the total length of one rendered log line.
 *   <li>{@code @Sensitive} / {@code @DoNotLog} / {@code @DoLog} — placed on a <b>field, parameter,
 *       method, or type</b> to control how that value is logged: {@code @Sensitive} masks it,
 *       {@code @DoNotLog} drops its slot entirely, {@code @DoLog} forces it in the clear
 *       (overriding an outer {@code @Sensitive}). For example:
 *       <pre>{@code
 * public record PaymentRequest(String orderId, @Sensitive String cardNumber) {}
 *
 * public class Account {
 *     @Sensitive private final String secret;
 * }
 *
 * @DoNotLog
 * public class AuditEntry { ... }
 *
 * void charge(@Sensitive String card, long amount);
 * }</pre>
 * </ul>
 */
@LogRegistry
@MethodLoggingProfile(
        includePackages = {"com.example.batch"},
        includeClassSuffixes = {"Processor"})
@MethodLoggingProfile(
        includePackages = {"com.example.showcase.step"},
        includeClassSuffixes = {"Writer", "Reader"},
        entryLevel = LogLevel.DEBUG,
        exitLevel = LogLevel.DEBUG)
@ToStringProfile(
        includePackages = {"com.example.showcase.model"},
        includeClassSuffixes = {"Item", "Record"})
@ToStringProfile(
        includePackages = {"com.example.showcase.dto"},
        includeClassSuffixes = {"Request", "Response"})
@MaxMessageLength(512)
public final class AppLoggingConvention {

    private AppLoggingConvention() {}
}
