package abs.e2e;

import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Java 17's launcher reads @files in the native platform encoding, not UTF-8. */
public final class ArgFileWriter {
    public static void main(String[] args) throws Exception {
        Charset nativeCharset = Charset.forName(System.getProperty("sun.jnu.encoding", Charset.defaultCharset().name()));
        var bytes = nativeCharset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(Files.readString(Path.of(args[0]), StandardCharsets.UTF_8)));
        byte[] output = new byte[bytes.remaining()];
        bytes.get(output);
        Files.write(Path.of(args[1]), output);
        System.out.println(nativeCharset.name());
    }
}
