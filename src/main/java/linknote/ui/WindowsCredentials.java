package linknote.ui;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;

/** One generic credential per Windows account, persisted on this machine only. */
final class WindowsCredentials {
    private static final int GENERIC = 1, LOCAL_MACHINE = 2, NOT_FOUND = 1168;

    interface Api extends StdCallLibrary {
        boolean CredReadW(WString target, int type, int flags, PointerByReference result);
        boolean CredWriteW(Entry entry, int flags);
        boolean CredDeleteW(WString target, int type, int flags);
        void CredFree(Pointer pointer);
    }

    @Structure.FieldOrder({"flags", "type", "name", "comment", "time", "size", "data",
            "persist", "count", "attributes", "alias", "user"})
    public static class Entry extends Structure {
        public int flags, type;
        public WString name, comment;
        public long time;
        public int size;
        public Pointer data;
        public int persist, count;
        public Pointer attributes;
        public WString alias, user;

        public Entry() {}
        Entry(Pointer p) { super(p); read(); }
    }

    private final WString target;
    WindowsCredentials(String name) { target = new WString(name); }

    byte[] call(String op, byte[] data) throws IOException {
        try {
            var api = Native.load("Advapi32", Api.class);
            switch (op) {
                case "save" -> {
                    if (data.length == 0 || data.length > 2560) throw new IOException();
                    try (var buffer = new Memory(data.length)) {
                        var entry = new Entry();
                        entry.name = target;
                        entry.type = GENERIC;
                        entry.persist = LOCAL_MACHINE;
                        entry.user = new WString("LinkNote");
                        entry.data = buffer;
                        entry.size = data.length;
                        buffer.write(0, data, 0, data.length);
                        boolean saved = api.CredWriteW(entry, 0);
                        buffer.clear();
                        if (!saved) throw new IOException("CredWrite");
                    }
                }
                case "clear" -> {
                    if (!api.CredDeleteW(target, GENERIC, 0) && Native.getLastError() != NOT_FOUND)
                        throw new IOException("CredDelete");
                }
                case "load" -> {
                    var ref = new PointerByReference();
                    if (api.CredReadW(target, GENERIC, 0, ref)) {
                        var pointer = ref.getValue();
                        try {
                            var entry = new Entry(pointer);
                            if (entry.size <= 0 || entry.size > 2560 || entry.data == null) throw new IOException();
                            return entry.data.getByteArray(0, entry.size);
                        } finally { api.CredFree(pointer); }
                    }
                    if (Native.getLastError() != NOT_FOUND) throw new IOException("CredRead " + Native.getLastError());
                }
                default -> throw new IllegalArgumentException(op);
            }
            return new byte[0];
        } catch (LinkageError unavailable) {
            throw new IOException("Windows 凭据接口不可用。", unavailable);
        }
    }
}
