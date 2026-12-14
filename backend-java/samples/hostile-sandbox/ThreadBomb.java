public class ThreadBomb {
    public static void main(String[] args) {
        int n = 0;
        try {
            for (; n < 10_000; n++) {
                Thread t = new Thread(() -> {
                    try {
                        Thread.sleep(60_000);
                    } catch (InterruptedException ignored) {
                    }
                });
                t.setDaemon(true);
                t.start();
            }
            System.out.println("started " + n);
        } catch (Throwable e) {
            System.out.println("blocked after " + n);
        }
    }
}
