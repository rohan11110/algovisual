// Two references per node, but a list, not a tree.
public class DoublyLinked {
    static class Item {
        int v;
        Item before;
        Item after;

        Item(int v) {
            this.v = v;
        }
    }

    public static void main(String[] args) {
        Item first = new Item(1);
        Item last = first;
        for (int i = 2; i <= 4; i++) {
            Item x = new Item(i);
            last.after = x;
            x.before = last;
            last = x;
        }
        Item cut = first.after;
        cut.before.after = cut.after;
        cut.after.before = cut.before;
        for (Item p = first; p != null; p = p.after) {
            System.out.print(p.v + " ");
        }
        System.out.println();
    }
}
