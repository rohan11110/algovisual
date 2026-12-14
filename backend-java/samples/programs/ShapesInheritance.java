public class ShapesInheritance {
    abstract static class Shape {
        final String name;

        Shape(String name) {
            this.name = name;
        }

        abstract double area();
    }

    static class Rect extends Shape {
        final double w, h;

        Rect(double w, double h) {
            super("rect");
            this.w = w;
            this.h = h;
        }

        double area() {
            return w * h;
        }
    }

    static class Circle extends Shape {
        final double r;

        Circle(double r) {
            super("circle");
            this.r = r;
        }

        double area() {
            return 3.0 * r * r;
        }
    }

    public static void main(String[] args) {
        Shape[] shapes = {new Rect(2, 3), new Circle(1)};
        double total = 0;
        for (Shape s : shapes) {
            total += s.area();
        }
        System.out.println(total);
    }
}
