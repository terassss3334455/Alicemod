package net.teramods.alicemod.uecs.analysis;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Minimal Java 17 class-file header/member reader. Does not load or define the class. */
public final class UecsClassFileReader {
    private UecsClassFileReader() { }

    public static UecsClassMetadata read(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length < 10 || bytes.length > 16 * 1024 * 1024)
            throw new IOException("class size outside analysis bounds");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 0xCAFEBABE) throw new IOException("bad class magic");
            in.readUnsignedShort();
            int major = in.readUnsignedShort();
            int cpCount = in.readUnsignedShort();
            Object[] cp = new Object[cpCount];
            int[] tags = new int[cpCount];
            int methodRefs = 0, fieldRefs = 0;
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                tags[i] = tag;
                switch (tag) {
                    case 1 -> cp[i] = in.readUTF();
                    case 3, 4 -> in.readInt();
                    case 5, 6 -> { in.readLong(); i++; }
                    case 7, 8, 16, 19, 20 -> cp[i] = in.readUnsignedShort();
                    case 9 -> { in.readUnsignedShort(); in.readUnsignedShort(); fieldRefs++; }
                    case 10, 11 -> { in.readUnsignedShort(); in.readUnsignedShort(); methodRefs++; }
                    case 12, 17, 18 -> { in.readUnsignedShort(); in.readUnsignedShort(); }
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); }
                    default -> throw new IOException("unknown constant-pool tag " + tag);
                }
            }
            in.readUnsignedShort(); // access flags
            int thisClass = in.readUnsignedShort();
            int superClass = in.readUnsignedShort();
            String className = className(cp, tags, thisClass);
            String superName = superClass == 0 ? "" : className(cp, tags, superClass);
            int interfaceCount = in.readUnsignedShort();
            List<String> interfaces = new ArrayList<>(Math.min(interfaceCount, 64));
            for (int i = 0; i < interfaceCount; i++) {
                String value = className(cp, tags, in.readUnsignedShort());
                if (interfaces.size() < 64) interfaces.add(value);
            }
            List<String> samples = new ArrayList<>();
            int fields = readMembers(in, cp, samples, "field");
            int methods = readMembers(in, cp, samples, "method");
            skipAttributes(in); // class attributes, bounded by the supplied byte array
            return new UecsClassMetadata(className, superName, interfaces, major, fields, methods,
                    samples, methodRefs, fieldRefs);
        }
    }

    private static int readMembers(DataInputStream in, Object[] cp, List<String> samples,
                                   String kind) throws IOException {
        int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            int access = in.readUnsignedShort();
            String name = utf(cp, in.readUnsignedShort());
            String descriptor = utf(cp, in.readUnsignedShort());
            if (samples.size() < 32) samples.add(kind + " " + name + descriptor + " access=0x" + Integer.toHexString(access));
            skipAttributes(in);
        }
        return count;
    }

    private static void skipAttributes(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            in.readUnsignedShort();
            long length = Integer.toUnsignedLong(in.readInt());
            if (length > 16L * 1024L * 1024L) throw new IOException("attribute too large");
            int remaining = (int) length;
            while (remaining > 0) {
                int skipped = in.skipBytes(remaining);
                if (skipped <= 0) throw new IOException("truncated attribute");
                remaining -= skipped;
            }
        }
    }

    private static String className(Object[] cp, int[] tags, int index) throws IOException {
        if (index <= 0 || index >= cp.length || tags[index] != 7 || !(cp[index] instanceof Integer nameIndex))
            throw new IOException("invalid class constant");
        return utf(cp, nameIndex).replace('/', '.');
    }

    private static String utf(Object[] cp, int index) throws IOException {
        if (index <= 0 || index >= cp.length || !(cp[index] instanceof String value))
            throw new IOException("invalid UTF8 constant");
        return value;
    }
}
