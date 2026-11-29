package io.github.escosis.hwtfaceswap.protocol;

import java.io.IOException;
import java.util.List;

/** Framing selected at verified connection readiness, never in response to a business failure. */
public final class WatchfaceSession {
    private final long epoch;
    private final boolean applicationCipher;

    private WatchfaceSession(long epoch, boolean applicationCipher) {
        this.epoch = epoch;
        this.applicationCipher = applicationCipher;
    }

    public static WatchfaceSession application(long epoch, boolean verified, CryptoSession cipher) throws IOException {
        if (!verified || cipher == null) throw new Core.Fault("VERIFIED_SESSION_REQUIRED");
        return new WatchfaceSession(epoch, true);
    }

    /** Trial framing for the proven ordinary 5A BR path, not a claim about every device's app-cipher policy. */
    public static WatchfaceSession bondedClassic(long epoch, LegacyBrHandshake handshake, boolean secureBonded)
            throws IOException {
        if (handshake == null || !handshake.ready(epoch)) throw new Core.Fault("LEGACY_BR_DISCOVERY_REQUIRED");
        requireBond(secureBonded);
        return new WatchfaceSession(epoch, false);
    }

    public boolean owns(long owner) { return epoch == owner; }
    public boolean usesApplicationCipher() { return applicationCipher; }

    public boolean wrapOutgoing(long owner, int service, int command, boolean wrapFileChunk, boolean secureBonded)
            throws IOException {
        requireOwner(owner);
        if (!Wire.businessPacket(service, command) || (service == FileTransfer.SERVICE && (command == 5 || command == 8))) {
            throw new Core.Fault("WATCHFACE_TX_ROUTE_INVALID");
        }
        if (!applicationCipher) {
            requireBond(secureBonded);
            return false;
        }
        // The negotiated raw-data exception is for 28/06 only. All modern controls stay wrapped.
        return service != FileTransfer.SERVICE || command != 6 || wrapFileChunk;
    }

    public List<TlvView.Part> readClassicReply(long owner, int service, int command, byte[] body, boolean secureBonded)
            throws IOException {
        requireOwner(owner);
        if (applicationCipher || !Wire.businessPacket(service, command)) {
            throw new Core.Fault("LEGACY_BR_WATCHFACE_RX_ROUTE_INVALID");
        }
        requireBond(secureBonded);
        List<TlvView.Part> fields = TlvView.decode(body);
        LegacyBrHandshake.requireUnwrapped(fields);
        return fields;
    }

    private void requireOwner(long owner) throws IOException {
        if (!owns(owner)) throw new Core.Fault("WATCHFACE_SESSION_STALE");
    }

    private static void requireBond(boolean secureBonded) throws IOException {
        if (!secureBonded) throw new Core.Fault("LEGACY_BR_SECURE_BOND_REQUIRED");
    }
}
