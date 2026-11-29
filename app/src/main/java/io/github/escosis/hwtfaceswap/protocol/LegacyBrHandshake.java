package io.github.escosis.hwtfaceswap.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;

/**
 * Ordinary 5A/RFCOMM authentication and read-only discovery for one bonded connection.
 * Based on the DeviceSDK 01/13 wire contract, cross-checked against Gadgetbridge Normal auth.
 * The proof is not an app transaction key. This state machine has no binding or business commands.
 */
public final class LegacyBrHandshake implements AutoCloseable {
    public static final int SERVICE = 0x01;
    public enum Phase {
        NEW(-1), LEGACY_AUTH(0x13), LEGACY_PRODUCT(0x07),
        LEGACY_SERVICES(0x02), LEGACY_COMMANDS(0x03), LEGACY_READY(-1), CLOSED(-1);

        public final int command;
        Phase(int command) { this.command = command; }
    }

    private final long epoch;
    private final LinkCapabilities caps;
    private final int version;
    private Phase phase = Phase.NEW;
    private byte[] expectedProof;

    public LegacyBrHandshake(long epoch, boolean secureBonded, LinkCapabilities caps,
                             List<TlvView.Part> status) throws IOException {
        if (!secureBonded) throw new Core.Fault("LEGACY_BR_SECURE_BOND_REQUIRED");
        this.epoch = epoch;
        this.caps = caps;
        version = caps.legacyBrAuthVersion();
        // Restrict initial support to the paired-and-available status seen on the GT 2 Pro.
        requireUnwrapped(status);
        requireSuccess(status, "LEGACY_BR_STATUS_REJECTED");
        TlvView.Part state = Wire.unique(status, 1);
        if (state == null || state.value.length != 1 || state.value[0] != 1) {
            throw new Core.Fault("LEGACY_BR_STATUS_UNSUPPORTED");
        }
    }

    public Phase phase() { return phase; }
    public int version() { return version; }

    public boolean expects(long owner, int service, int command) {
        return owner == epoch && service == SERVICE && phase.command >= 0 && command == phase.command;
    }

    public boolean ready(long owner) { return owner == epoch && phase == Phase.LEGACY_READY; }

    /** Begin once; only the expected peer proof needs to live until the reply. */
    public byte[] start(SecureRandom random) throws IOException {
        if (phase != Phase.NEW) throw new Core.Fault("LEGACY_BR_AUTH_ALREADY_STARTED");
        byte[] material = null, requestProof = null;
        byte[] nonces = new byte[32], versionAndNonce = new byte[18], clientNonce = new byte[16];
        try {
            material = HuaweiCrypto.normalBrProofMaterial(version);
            random.nextBytes(clientNonce);
            System.arraycopy(caps.serverNonce, 0, nonces, 0, 16);
            System.arraycopy(clientNonce, 0, nonces, 16, 16);
            versionAndNonce[0] = (byte) (version >>> 8);
            versionAndNonce[1] = (byte) version;
            System.arraycopy(clientNonce, 0, versionAndNonce, 2, 16);
            requestProof = computeProof(material, nonces, 0x00);
            expectedProof = computeProof(material, nonces, 0x10);
            ByteArrayOutputStream request = new ByteArrayOutputStream(54);
            request.write(Core.tlv(1, requestProof));
            request.write(Core.tlv(2, versionAndNonce));
            phase = Phase.LEGACY_AUTH;
            return request.toByteArray();
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        } finally {
            wipe(material);
            wipe(requestProof);
            wipe(nonces);
            wipe(versionAndNonce);
            wipe(clientNonce);
        }
    }

    private static byte[] computeProof(byte[] material, byte[] nonces, int direction) throws IOException {
        byte[] domainKey = Arrays.copyOf(material, material.length + 2), inner = null;
        domainKey[material.length] = 0x01;
        domainKey[material.length + 1] = (byte) direction;
        try {
            inner = HuaweiCrypto.hmac(domainKey, nonces);
            return HuaweiCrypto.hmac(inner, nonces);
        } finally {
            wipe(domainKey);
            wipe(inner);
        }
    }

    /** Called for the one outstanding route. A bad owned reply retires the entire handshake. */
    public byte[] acceptReply(long owner, int service, int command, List<TlvView.Part> fields) throws IOException {
        if (!expects(owner, service, command)) throw new Core.Fault("LEGACY_BR_REPLY_UNOWNED");
        try {
            requireUnwrapped(fields);
            requireSuccess(fields, phase == Phase.LEGACY_AUTH ? "LEGACY_BR_AUTH_REJECTED" : "LEGACY_BR_INIT_REJECTED");
            byte[] next;
            switch (phase) {
                case LEGACY_AUTH:
                    TlvView.Part proof = Wire.unique(fields, 1);
                    if (proof == null || proof.value.length != 32) throw new Core.Fault("LEGACY_BR_PROOF_MISSING_OR_LENGTH");
                    if (expectedProof == null || !MessageDigest.isEqual(expectedProof, proof.value)) {
                        throw new Core.Fault("LEGACY_BR_PROOF_MISMATCH");
                    }
                    wipe(expectedProof);
                    expectedProof = null;
                    next = WristInitialization.productRequest();
                    phase = Phase.LEGACY_PRODUCT;
                    return next;
                case LEGACY_PRODUCT:
                    boolean observedProductField = false;
                    for (TlvView.Part part : fields) {
                        if (part.value.length == 0) continue;
                        switch (part.tag) {
                            case 1: case 2: case 7: case 9: case 0x0a: case 0x11:
                                observedProductField = true;
                                break;
                            default: break;
                        }
                    }
                    if (!observedProductField) throw new Core.Fault("LEGACY_BR_PRODUCT_INFO_MISSING");
                    // Read-only subset of DeviceSDK discovery; no time/configuration/account writes.
                    next = LinkCapabilities.servicesRequest();
                    phase = Phase.LEGACY_SERVICES;
                    return next;
                case LEGACY_SERVICES:
                    caps.parseServices(fields, true);
                    next = caps.commandsForSupportedServices();
                    phase = Phase.LEGACY_COMMANDS;
                    return next;
                case LEGACY_COMMANDS:
                    caps.parseCommands(fields, true);
                    phase = Phase.LEGACY_READY;
                    return null;
                default:
                    throw new Core.Fault("LEGACY_BR_PHASE_INVALID");
            }
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    static void requireUnwrapped(List<TlvView.Part> fields) throws IOException {
        // Never reinterpret either a full or a malformed application envelope as unwrapped TLV.
        for (TlvView.Part part : fields) {
            if (part.tag >= 0x7c && part.tag <= 0x7e) throw new Core.Fault("LEGACY_BR_APP_ENVELOPE_UNSUPPORTED");
        }
    }

    private static void requireSuccess(List<TlvView.Part> fields, String failure) throws IOException {
        Long result = Wire.number(fields, 0x7f);
        if (result != null && result != 0 && result != 100000) throw new Core.Fault(failure);
    }

    private static void wipe(byte[] value) { if (value != null) Arrays.fill(value, (byte) 0); }

    @Override public void close() {
        phase = Phase.CLOSED;
        wipe(expectedProof);
        expectedProof = null;
    }
}
