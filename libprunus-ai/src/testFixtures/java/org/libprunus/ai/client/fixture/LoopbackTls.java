package org.libprunus.ai.client.fixture;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.security.auth.x500.X500Principal;

public record LoopbackTls(SSLContext serverContext, KeyStore trust) {

    private static final HexFormat HEX = HexFormat.of();
    private static final DateTimeFormatter CERTIFICATE_TIME =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss'Z'").withZone(ZoneOffset.UTC);

    private static final int IP_ADDRESS_NAME = 0x87;
    private static final int DNS_NAME = 0x82;

    public static LoopbackTls forAddress(InetAddress identity) throws GeneralSecurityException, IOException {
        return issued(IP_ADDRESS_NAME, identity.getAddress());
    }

    public static LoopbackTls forHost(String dnsName) throws GeneralSecurityException, IOException {
        return issued(DNS_NAME, dnsName.getBytes(US_ASCII));
    }

    private static LoopbackTls issued(int nameTag, byte[] name) throws GeneralSecurityException, IOException {
        KeyPair keys = KeyPairGenerator.getInstance("EC").generateKeyPair();
        Certificate certificate = certificate(keys, nameTag, name);
        KeyStore server = emptyStore();
        char[] keyProtection = new char[0];
        server.setKeyEntry("loopback", keys.getPrivate(), keyProtection, new Certificate[] {certificate});
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(server, keyProtection);

        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), null, null);
        KeyStore trust = emptyStore();
        trust.setCertificateEntry("loopback", certificate);
        return new LoopbackTls(context, trust);
    }

    public SSLContext clientContext() throws GeneralSecurityException {
        return clientContext(trust);
    }

    public static SSLContext clientContext(KeyStore trust) throws GeneralSecurityException {
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, managers.getTrustManagers(), null);
        return context;
    }

    private static KeyStore emptyStore() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        return store;
    }

    private static Certificate certificate(KeyPair keys, int nameTag, byte[] identity) throws GeneralSecurityException {
        byte[] signatureAlgorithm = der(0x30, der(0x06, HEX.parseHex("2a8648ce3d040302")));
        byte[] name = new X500Principal("CN=loopback").getEncoded();
        Instant now = Instant.now();
        byte[] validity = der(
                0x30, certificateTime(now.minus(1, ChronoUnit.DAYS)), certificateTime(now.plus(1, ChronoUnit.DAYS)));
        byte[] alternativeName =
                der(0x30, der(0x06, HEX.parseHex("551d11")), der(0x04, der(0x30, der(nameTag, identity))));
        byte[] serial =
                new BigInteger(96, new SecureRandom()).add(BigInteger.ONE).toByteArray();
        byte[] signed = der(
                0x30,
                der(0xa0, der(0x02, new byte[] {2})),
                der(0x02, serial),
                signatureAlgorithm,
                name,
                validity,
                name,
                keys.getPublic().getEncoded(),
                der(0xa3, der(0x30, alternativeName)));
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(keys.getPrivate());
        signature.update(signed);
        byte[] encoded = der(0x30, signed, signatureAlgorithm, der(0x03, new byte[] {0}, signature.sign()));
        return CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(encoded));
    }

    private static byte[] certificateTime(Instant time) {
        return der(0x18, CERTIFICATE_TIME.format(time).getBytes(US_ASCII));
    }

    private static byte[] der(int tag, byte[]... parts) {
        int size = 0;
        for (byte[] part : parts) {
            size += part.length;
        }
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        encoded.write(tag);
        if (size > 255) {
            encoded.write(0x82);
            encoded.write(size >>> 8);
        } else if (size > 127) {
            encoded.write(0x81);
        }
        encoded.write(size);
        for (byte[] part : parts) {
            encoded.writeBytes(part);
        }
        return encoded.toByteArray();
    }
}
