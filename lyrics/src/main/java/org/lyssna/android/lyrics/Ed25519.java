package org.lyssna.android.lyrics;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Checks Ed25519 signatures (RFC 8032), which Android offers apps only from version 13. */
final class Ed25519 {
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger ORDER = BigInteger.ONE.shiftLeft(252)
        .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger ROOT = BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    private static final Point ZERO = new Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);
    private static final Point BASE = base();

    private Ed25519() {
    }

    static boolean verify(byte[] key, byte[] message, byte[] signature) {
        if (key.length != 32 || signature.length != 64) return false;
        byte[] commitment = Arrays.copyOf(signature, 32);
        BigInteger scalar = number(Arrays.copyOfRange(signature, 32, 64));
        Point signer = decode(key);
        Point expected = decode(commitment);
        if (signer == null || expected == null || scalar.compareTo(ORDER) >= 0 || small(signer) || small(expected)) return false;
        BigInteger challenge = number(hash(commitment, key, message)).mod(ORDER);
        return multiply(BASE, scalar).same(add(expected, multiply(signer, challenge)));
    }

    private record Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
        private boolean same(Point other) {
            return x.multiply(other.z).subtract(other.x.multiply(z)).mod(P).signum() == 0
                && y.multiply(other.z).subtract(other.y.multiply(z)).mod(P).signum() == 0;
        }
    }

    private static boolean small(Point point) {
        return multiply(point, BigInteger.valueOf(8)).same(ZERO);
    }

    private static Point add(Point a, Point b) {
        BigInteger first = a.y.subtract(a.x).multiply(b.y.subtract(b.x)).mod(P);
        BigInteger second = a.y.add(a.x).multiply(b.y.add(b.x)).mod(P);
        BigInteger third = a.t.multiply(b.t).mod(P).multiply(D).shiftLeft(1).mod(P);
        BigInteger fourth = a.z.multiply(b.z).shiftLeft(1).mod(P);
        BigInteger e = second.subtract(first);
        BigInteger f = fourth.subtract(third);
        BigInteger g = fourth.add(third);
        BigInteger h = second.add(first);
        return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P));
    }

    private static Point multiply(Point point, BigInteger scalar) {
        Point result = ZERO;
        for (int bit = scalar.bitLength() - 1; bit >= 0; bit--) {
            result = add(result, result);
            if (scalar.testBit(bit)) result = add(result, point);
        }
        return result;
    }

    private static Point base() {
        byte[] encoded = new byte[32];
        Arrays.fill(encoded, (byte) 0x66);
        encoded[0] = 0x58;
        return decode(encoded);
    }

    private static Point decode(byte[] encoded) {
        byte[] copy = encoded.clone();
        boolean odd = (copy[31] & 0x80) != 0;
        copy[31] &= 0x7f;
        BigInteger y = number(copy);
        if (y.compareTo(P) >= 0) return null;
        BigInteger square = y.multiply(y).mod(P);
        BigInteger xx = square.subtract(BigInteger.ONE)
            .multiply(D.multiply(square).add(BigInteger.ONE).modInverse(P)).mod(P);
        BigInteger x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0) x = x.multiply(ROOT).mod(P);
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0 || x.signum() == 0 && odd) return null;
        if (x.testBit(0) != odd) x = P.subtract(x);
        return new Point(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private static BigInteger number(byte[] littleEndian) {
        byte[] reversed = new byte[littleEndian.length];
        for (int i = 0; i < reversed.length; i++) reversed[i] = littleEndian[reversed.length - 1 - i];
        return new BigInteger(1, reversed);
    }

    private static byte[] hash(byte[]... parts) {
        try {
            var digest = MessageDigest.getInstance("SHA-512");
            for (byte[] part : parts) digest.update(part);
            return digest.digest();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
