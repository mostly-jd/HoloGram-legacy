package org.hologram.messenger.util;

import android.graphics.Bitmap;

/**
 * Pure Java, zero-dependency QR Code encoder (Versions 1 to 10, Byte mode, ECC Level L)
 * for Android 4.1 (API 16) with minimal memory footprint (~8 KB heap).
 */
public final class QrCodeGenerator {

    // Byte capacity for ECC Level L (versions 1..10)
    private static final int[] CAPACITY_L = {
            0, 17, 32, 53, 78, 106, 134, 154, 192, 230, 271
    };

    // Total data codewords for ECC Level L (versions 1..10)
    private static final int[] DATA_CODEWORDS_L = {
            0, 19, 34, 55, 80, 108, 136, 156, 194, 232, 274
    };

    // EC codewords per block for ECC Level L (versions 1..10)
    private static final int[] EC_CODEWORDS_PER_BLOCK_L = {
            0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18
    };

    // Number of blocks in group 1 for ECC Level L (versions 1..10)
    private static final int[] NUM_BLOCKS_G1_L = {
            0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2
    };

    // Number of blocks in group 2 for ECC Level L (versions 1..10)
    private static final int[] NUM_BLOCKS_G2_L = {
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2
    };

    // Alignment pattern center coordinates per version (1..10)
    private static final int[][] ALIGNMENT_POSITIONS = {
            {},
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50}
    };

    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x;
            GF_LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= 0x11d;
            }
        }
        for (int i = 255; i < 512; i++) {
            GF_EXP[i] = GF_EXP[i - 255];
        }
    }

    private QrCodeGenerator() {}

    /**
     * Encodes the given UTF-8 string into an RGB_565 Bitmap with quiet zone.
     * Returns null if text is null, empty, or exceeds version 10 capacity (271 bytes).
     */
    public static Bitmap encodeToBitmap(String text, int targetSizePx) {
        if (text == null || text.length() == 0) return null;
        byte[] data;
        try {
            data = text.getBytes("UTF-8");
        } catch (Exception e) {
            return null;
        }

        int version = -1;
        for (int v = 1; v <= 10; v++) {
            if (data.length <= CAPACITY_L[v]) {
                version = v;
                break;
            }
        }
        if (version < 0) return null;

        int size = 17 + version * 4;
        byte[][] modules = new byte[size][size]; // 0 = unset, 1 = light, 2 = dark
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(version, size, modules, isFunction);

        byte[] codewords = encodeDataAndEcc(version, data);
        drawCodewords(size, modules, isFunction, codewords);

        int bestMask = 0;
        int minPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(size, modules, isFunction, mask);
            drawFormatBits(size, modules, isFunction, mask);
            int penalty = calculatePenalty(size, modules);
            if (penalty < minPenalty) {
                minPenalty = penalty;
                bestMask = mask;
            }
            applyMask(size, modules, isFunction, mask); // revert
        }

        applyMask(size, modules, isFunction, bestMask);
        drawFormatBits(size, modules, isFunction, bestMask);

        int quietZone = 4;
        int totalModules = size + quietZone * 2;
        int scale = Math.max(3, targetSizePx / totalModules);
        int imgSize = totalModules * scale;

        int[] pixels = new int[imgSize * imgSize];
        final int white = 0xFFFFFFFF;
        final int black = 0xFF000000;

        for (int py = 0; py < imgSize; py++) {
            int my = (py / scale) - quietZone;
            int rowOffset = py * imgSize;
            for (int px = 0; px < imgSize; px++) {
                int mx = (px / scale) - quietZone;
                boolean dark = (mx >= 0 && mx < size && my >= 0 && my < size && modules[my][mx] == 2);
                pixels[rowOffset + px] = dark ? black : white;
            }
        }

        Bitmap bmp = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.RGB_565);
        bmp.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bmp;
    }

    private static void drawFunctionPatterns(int version, int size, byte[][] modules, boolean[][] isFunction) {
        // Finder patterns + separators
        drawFinderPattern(0, 0, size, modules, isFunction);
        drawFinderPattern(size - 7, 0, size, modules, isFunction);
        drawFinderPattern(0, size - 7, size, modules, isFunction);

        // Timing patterns
        for (int i = 8; i < size - 8; i++) {
            byte val = (byte) ((i % 2 == 0) ? 2 : 1);
            setFunctionModule(i, 6, val, modules, isFunction);
            setFunctionModule(6, i, val, modules, isFunction);
        }

        // Alignment patterns
        int[] alignPos = ALIGNMENT_POSITIONS[version];
        int numAlign = alignPos.length;
        for (int i = 0; i < numAlign; i++) {
            for (int j = 0; j < numAlign; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == numAlign - 1) || (i == numAlign - 1 && j == 0)) {
                    continue;
                }
                drawAlignmentPattern(alignPos[i], alignPos[j], modules, isFunction);
            }
        }

        // Dark module
        setFunctionModule(8, size - 8, (byte) 2, modules, isFunction);

        // Reserve format info areas
        for (int i = 0; i < 9; i++) {
            if (i != 6) {
                isFunction[8][i] = true;
                isFunction[i][8] = true;
            }
        }
        for (int i = 0; i < 8; i++) {
            isFunction[8][size - 1 - i] = true;
            isFunction[size - 1 - i][8] = true;
        }

        // Version info for version >= 7
        if (version >= 7) {
            int rem = version;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ (((rem >>> 11) & 1) * 0x1F25);
            }
            int bits = (version << 12) | rem;
            for (int i = 0; i < 18; i++) {
                byte bit = (byte) (((bits >>> i) & 1) != 0 ? 2 : 1);
                int a = size - 11 + (i % 3);
                int b = i / 3;
                setFunctionModule(a, b, bit, modules, isFunction);
                setFunctionModule(b, a, bit, modules, isFunction);
            }
        }
    }

    private static void drawFinderPattern(int x, int y, int size, byte[][] modules, boolean[][] isFunction) {
        for (int dy = -1; dy <= 7; dy++) {
            for (int dx = -1; dx <= 7; dx++) {
                int xx = x + dx;
                int yy = y + dy;
                if (xx < 0 || xx >= size || yy < 0 || yy >= size) continue;
                int dist = Math.max(Math.abs(dx - 3), Math.abs(dy - 3));
                byte val = (byte) ((dist != 2 && dist != 4) ? 2 : 1);
                setFunctionModule(xx, yy, val, modules, isFunction);
            }
        }
    }

    private static void drawAlignmentPattern(int cx, int cy, byte[][] modules, boolean[][] isFunction) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                byte val = (byte) (dist != 1 ? 2 : 1);
                setFunctionModule(cx + dx, cy + dy, val, modules, isFunction);
            }
        }
    }

    private static void setFunctionModule(int x, int y, byte val, byte[][] modules, boolean[][] isFunction) {
        modules[y][x] = val;
        isFunction[y][x] = true;
    }

    private static byte[] encodeDataAndEcc(int version, byte[] data) {
        int totalDataCodewords = DATA_CODEWORDS_L[version];
        int[] bitBuf = new int[totalDataCodewords * 8];
        int bitLen = 0;

        // Mode indicator: Byte = 0100 (4 bits)
        bitLen = appendBits(bitBuf, bitLen, 4, 4);
        // Character count indicator: 8 bits for versions 1..9, 16 bits for version 10
        int countBits = (version <= 9) ? 8 : 16;
        bitLen = appendBits(bitBuf, bitLen, data.length, countBits);

        for (byte b : data) {
            bitLen = appendBits(bitBuf, bitLen, b & 0xFF, 8);
        }

        int capacityBits = totalDataCodewords * 8;
        int terminatorLen = Math.min(4, capacityBits - bitLen);
        bitLen = appendBits(bitBuf, bitLen, 0, terminatorLen);
        while (bitLen % 8 != 0) {
            bitBuf[bitLen++] = 0;
        }

        byte[] dataCodewords = new byte[totalDataCodewords];
        int byteIdx = 0;
        for (int i = 0; i < bitLen; i += 8) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | bitBuf[i + b];
            }
            dataCodewords[byteIdx++] = (byte) val;
        }

        int padToggle = 0;
        while (byteIdx < totalDataCodewords) {
            dataCodewords[byteIdx++] = (byte) (padToggle == 0 ? 0xEC : 0x11);
            padToggle ^= 1;
        }

        int numG1 = NUM_BLOCKS_G1_L[version];
        int numG2 = NUM_BLOCKS_G2_L[version];
        int numBlocks = numG1 + numG2;
        int ecLen = EC_CODEWORDS_PER_BLOCK_L[version];

        int shortBlockDataLen = totalDataCodewords / numBlocks;
        int longBlockDataLen = shortBlockDataLen + 1;

        byte[][] dataBlocks = new byte[numBlocks][];
        byte[][] ecBlocks = new byte[numBlocks][];
        byte[] poly = rsGeneratorPoly(ecLen);

        int offset = 0;
        for (int i = 0; i < numBlocks; i++) {
            int len = (i < numG1) ? shortBlockDataLen : longBlockDataLen;
            byte[] block = new byte[len];
            System.arraycopy(dataCodewords, offset, block, 0, len);
            offset += len;
            dataBlocks[i] = block;
            ecBlocks[i] = rsComputeRemainder(block, poly);
        }

        byte[] result = new byte[totalDataCodewords + numBlocks * ecLen];
        int rIdx = 0;
        for (int i = 0; i < longBlockDataLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                if (i < dataBlocks[b].length) {
                    result[rIdx++] = dataBlocks[b][i];
                }
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[rIdx++] = ecBlocks[b][i];
            }
        }
        return result;
    }

    private static int appendBits(int[] buf, int pos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            buf[pos++] = (val >>> i) & 1;
        }
        return pos;
    }

    private static byte[] rsGeneratorPoly(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte) gfMul(result[j] & 0xFF, root);
                if (j + 1 < degree) {
                    result[j] ^= result[j + 1];
                }
            }
            root = gfMul(root, 0x02);
        }
        return result;
    }

    private static byte[] rsComputeRemainder(byte[] data, byte[] poly) {
        int degree = poly.length;
        byte[] rem = new byte[degree];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, degree - 1);
            rem[degree - 1] = 0;
            for (int i = 0; i < degree; i++) {
                rem[i] ^= (byte) gfMul(poly[i] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static int gfMul(int x, int y) {
        if (x == 0 || y == 0) return 0;
        return GF_EXP[GF_LOG[x] + GF_LOG[y]];
    }

    private static void drawCodewords(int size, byte[][] modules, boolean[][] isFunction, byte[] data) {
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? (size - 1 - vert) : vert;
                    if (!isFunction[y][x]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = (((data[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0);
                            bitIdx++;
                        }
                        modules[y][x] = (byte) (dark ? 2 : 1);
                    }
                }
            }
        }
    }

    private static void applyMask(int size, byte[][] modules, boolean[][] isFunction, int mask) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (isFunction[y][x]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    case 7: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: invert = false;
                }
                if (invert) {
                    modules[y][x] = (byte) (modules[y][x] == 2 ? 1 : 2);
                }
            }
        }
    }

    private static void drawFormatBits(int size, byte[][] modules, boolean[][] isFunction, int mask) {
        // ECC Level L = 01
        int data = (1 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) {
            setFunctionModule(8, i, (byte) (((bits >>> i) & 1) != 0 ? 2 : 1), modules, isFunction);
        }
        setFunctionModule(8, 7, (byte) (((bits >>> 6) & 1) != 0 ? 2 : 1), modules, isFunction);
        setFunctionModule(8, 8, (byte) (((bits >>> 7) & 1) != 0 ? 2 : 1), modules, isFunction);
        setFunctionModule(7, 8, (byte) (((bits >>> 8) & 1) != 0 ? 2 : 1), modules, isFunction);
        for (int i = 9; i < 15; i++) {
            setFunctionModule(14 - i, 8, (byte) (((bits >>> i) & 1) != 0 ? 2 : 1), modules, isFunction);
        }

        for (int i = 0; i < 8; i++) {
            setFunctionModule(size - 1 - i, 8, (byte) (((bits >>> i) & 1) != 0 ? 2 : 1), modules, isFunction);
        }
        for (int i = 8; i < 15; i++) {
            setFunctionModule(8, size - 15 + i, (byte) (((bits >>> i) & 1) != 0 ? 2 : 1), modules, isFunction);
        }
        setFunctionModule(8, size - 8, (byte) 2, modules, isFunction);
    }

    private static int calculatePenalty(int size, byte[][] modules) {
        int penalty = 0;
        // Rule 1: adjacent modules in row/column
        for (int y = 0; y < size; y++) {
            int runColor = 0;
            int runLen = 0;
            for (int x = 0; x < size; x++) {
                if (modules[y][x] == runColor) {
                    runLen++;
                    if (runLen == 5) penalty += 3;
                    else if (runLen > 5) penalty += 1;
                } else {
                    runColor = modules[y][x];
                    runLen = 1;
                }
            }
        }
        for (int x = 0; x < size; x++) {
            int runColor = 0;
            int runLen = 0;
            for (int y = 0; y < size; y++) {
                if (modules[y][x] == runColor) {
                    runLen++;
                    if (runLen == 5) penalty += 3;
                    else if (runLen > 5) penalty += 1;
                } else {
                    runColor = modules[y][x];
                    runLen = 1;
                }
            }
        }
        // Rule 2: 2x2 blocks
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                byte c = modules[y][x];
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) {
                    penalty += 3;
                }
            }
        }
        // Rule 3: 1:1:3:1:1 finder-like patterns in rows and columns
        for (int y = 0; y < size; y++) {
            for (int x = 0; x <= size - 11; x++) {
                if (matchesFinderPattern(modules[y][x], modules[y][x + 1], modules[y][x + 2],
                        modules[y][x + 3], modules[y][x + 4], modules[y][x + 5], modules[y][x + 6],
                        modules[y][x + 7], modules[y][x + 8], modules[y][x + 9], modules[y][x + 10])) {
                    penalty += 40;
                }
            }
        }
        for (int x = 0; x < size; x++) {
            for (int y = 0; y <= size - 11; y++) {
                if (matchesFinderPattern(modules[y][x], modules[y + 1][x], modules[y + 2][x],
                        modules[y + 3][x], modules[y + 4][x], modules[y + 5][x], modules[y + 6][x],
                        modules[y + 7][x], modules[y + 8][x], modules[y + 9][x], modules[y + 10][x])) {
                    penalty += 40;
                }
            }
        }
        // Rule 4: balance of dark and light modules
        int darkCount = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (modules[y][x] == 2) darkCount++;
            }
        }
        int total = size * size;
        int k = Math.abs(darkCount * 20 - total * 10) / total;
        penalty += k * 10;
        return penalty;
    }

    private static boolean matchesFinderPattern(byte m0, byte m1, byte m2, byte m3, byte m4,
                                                byte m5, byte m6, byte m7, byte m8, byte m9, byte m10) {
        // 1:1:3:1:1 (dark=2, light=1) preceded or followed by 4 light modules
        boolean core = (m4 == 2 && m5 == 1 && m6 == 2 && m7 == 2 && m8 == 2 && m9 == 1 && m10 == 2);
        boolean leadLight = (m0 == 1 && m1 == 1 && m2 == 1 && m3 == 1);
        if (core && leadLight) return true;
        boolean coreFront = (m0 == 2 && m1 == 1 && m2 == 2 && m3 == 2 && m4 == 2 && m5 == 1 && m6 == 2);
        boolean trailLight = (m7 == 1 && m8 == 1 && m9 == 1 && m10 == 1);
        return coreFront && trailLight;
    }
}
