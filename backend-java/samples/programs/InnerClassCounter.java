public class InnerClassCounter {
    private int count;

    class Incrementer {
        void run(int times) {
            for (int i = 0; i < times; i++) {
                count++;
            }
        }
    }

    public static void main(String[] args) {
        InnerClassCounter outer = new InnerClassCounter();
        InnerClassCounter.Incrementer inc = outer.new Incrementer();
        inc.run(3);
        System.out.println(outer.count);
    }
}
