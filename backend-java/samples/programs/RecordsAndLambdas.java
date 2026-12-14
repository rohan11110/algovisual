import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class RecordsAndLambdas {
    record Point(int x, int y) {
        int dist2() {
            return x * x + y * y;
        }
    }

    public static void main(String[] args) {
        List<Point> pts = new ArrayList<>();
        pts.add(new Point(3, 4));
        pts.add(new Point(1, 1));
        pts.add(new Point(0, 2));
        pts.sort(Comparator.comparingInt(p -> p.dist2()));
        for (Point p : pts) {
            System.out.println(p.x() + "," + p.y());
        }
    }
}
