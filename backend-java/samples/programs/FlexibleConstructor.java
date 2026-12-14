public class FlexibleConstructor {
    static class Base {
        final int size;

        Base(int size) {
            this.size = size;
        }
    }

    static class Checked extends Base {
        final String label;

        Checked(int size, String label) {
            if (size < 0) {
                throw new IllegalArgumentException("negative");
            }
            int doubled = size * 2;
            this.label = label;
            super(doubled);
        }
    }

    public static void main(String[] args) {
        Checked c = new Checked(4, "box");
        System.out.println(c.label + " " + c.size);
        try {
            new Checked(-1, "bad");
        } catch (IllegalArgumentException e) {
            System.out.println("rejected " + e.getMessage());
        }
        System.out.println("after");
    }
}
