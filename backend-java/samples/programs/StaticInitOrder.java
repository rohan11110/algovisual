public class StaticInitOrder {
    static int[] squares = new int[5];
    static final String LABEL;

    static {
        for (int i = 0; i < squares.length; i++) {
            squares[i] = i * i;
        }
        LABEL = "squares";
    }

    static class Config {
        static int limit = compute();

        static int compute() {
            return squares[4] + 1;
        }
    }

    public static void main(String[] args) {
        System.out.println(LABEL + " " + squares[3] + " limit " + Config.limit);
    }
}
