public class EnumSwitch {
    enum Dir { NORTH, EAST, SOUTH, WEST }

    static Dir turnRight(Dir d) {
        return switch (d) {
            case NORTH -> Dir.EAST;
            case EAST -> Dir.SOUTH;
            case SOUTH -> Dir.WEST;
            case WEST -> Dir.NORTH;
        };
    }

    public static void main(String[] args) {
        Dir d = Dir.NORTH;
        for (int i = 0; i < 5; i++) {
            d = turnRight(d);
        }
        System.out.println(d);
    }
}
