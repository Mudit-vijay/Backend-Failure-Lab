package io.github.muditvijay.bfl.worker;

/** Child process used to exercise actual pipe, timeout and exit behavior. */
public final class ProcessFixture {
    public static void main(String[] args) throws InterruptedException {
        switch (args[0]) {
            case "both" -> {
                Thread out = Thread.ofPlatform().start(() -> {
                    for (int i = 0; i < 20_000; i++) System.out.print("output-");
                });
                Thread err = Thread.ofPlatform().start(() -> {
                    for (int i = 0; i < 20_000; i++) System.err.print("error-");
                });
                out.join();
                err.join();
            }
            case "sleep" -> Thread.sleep(30_000);
            case "flood" -> {
                while (true) System.out.println("bounded-output-check");
            }
            case "fail" -> {
                System.err.println("fixture failure");
                System.exit(7);
            }
            default -> throw new IllegalArgumentException("Unknown fixture");
        }
    }
}
