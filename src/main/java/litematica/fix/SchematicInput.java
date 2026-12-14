package litematica.fix;

import java.io.BufferedInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Single-reader NBT stream. MaLiLib still parses tags and enforces the size and depth limits. */
public final class SchematicInput extends BufferedInputStream implements DataInput {
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private final DataInputStream data = new DataInputStream(this);
    private boolean lineMode;

    public SchematicInput(InputStream source) {
        super(source, 64 * 1024);
    }

    @Override public long readLong() throws IOException {
        // BlockStates can contain millions of consecutive longs. Avoid copying each one
        // through DataInputStream's scratch array. Let the JDK handle refills and EOF.
        byte[] buffer = buf;
        if (buffer == null || count - pos < Long.BYTES || lineMode) return data.readLong();
        long value = (long) LONG.get(buffer, pos);
        pos += Long.BYTES;
        return value;
    }

    @Override public void readFully(byte[] b) throws IOException { data.readFully(b); }
    @Override public void readFully(byte[] b, int off, int len) throws IOException { data.readFully(b, off, len); }
    @Override public int skipBytes(int n) throws IOException { return data.skipBytes(n); }
    @Override public boolean readBoolean() throws IOException { return data.readBoolean(); }
    @Override public byte readByte() throws IOException { return data.readByte(); }
    @Override public int readUnsignedByte() throws IOException { return data.readUnsignedByte(); }
    @Override public short readShort() throws IOException { return data.readShort(); }
    @Override public int readUnsignedShort() throws IOException { return data.readUnsignedShort(); }
    @Override public char readChar() throws IOException { return data.readChar(); }
    @Override public int readInt() throws IOException { return data.readInt(); }
    @Override public float readFloat() throws IOException { return data.readFloat(); }
    @Override public double readDouble() throws IOException { return data.readDouble(); }
    @Override public String readUTF() throws IOException { return data.readUTF(); }

    @SuppressWarnings("deprecation")
    @Override public String readLine() throws IOException {
        lineMode = true; // readLine can install a pushback stream inside the delegate.
        return data.readLine();
    }
}
