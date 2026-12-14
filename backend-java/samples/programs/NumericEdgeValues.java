public class NumericEdgeValues {
    public static void main(String[] args) {
        long big = Long.MAX_VALUE;
        double inf = 1.0 / 0.0;
        double nan = 0.0 / 0.0;
        float f = 1.5f;
        char c = 'Q';
        boolean flag = big > 0;
        byte b = (byte) 200;
        short s = (short) 40000;
        System.out.println(big + " " + inf + " " + nan + " " + f + " " + c + " " + flag + " " + b + " " + s);
    }
}
