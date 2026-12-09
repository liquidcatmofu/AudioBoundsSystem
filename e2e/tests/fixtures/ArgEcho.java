package abs.e2e;
public final class ArgEcho {
    public static void main(String[] args) {
        args[0].codePoints().forEach(value -> System.out.print(value + ","));
    }
}
