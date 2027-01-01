package eu.pulzargames.remote;

import android.view.KeyEvent;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public final class ControllerChecks {
    private static void require(boolean valid, String why) {
        if (!valid) throw new AssertionError(why);
    }

    private static void coordinates() {
        Viewport v = new Viewport();
        Random random = new Random(1985);
        for (int i = 0; i < 10_000; ++i) {
            v.reset();
            v.fit(40, 100, 320 + random.nextInt(2200), 250 + random.nextInt(2100),
                    .4f + 2.8f * random.nextFloat());
            float x = v.left + random.nextFloat() * v.width;
            float y = v.top + random.nextFloat() * v.height;
            float dx = v.desktopX(x), dy = v.desktopY(y);
            v.zoomPan(x, y, x, y, 1 + 20 * random.nextFloat());
            require(Math.abs(v.desktopX(x) - dx) < 1e-5 && Math.abs(v.desktopY(y) - dy) < 1e-5,
                    "Pinch anchor moved");
            v.zoomPan(x, y, random.nextFloat() * 3000, random.nextFloat() * 4000, 1);
            require(v.x >= 0 && v.y >= 0 && v.x + v.extent <= 1.00001
                    && v.y + v.extent <= 1.00001 && v.extent >= .0625f, "Crop escaped desktop");
            require(Math.abs(v.phoneX(v.desktopX(x)) - x) < .01f
                    && Math.abs(v.phoneY(v.desktopY(y)) - y) < .01f, "Coordinate transform drift");
            require(!v.contains(v.left - 3, v.top + 1), "Accepted letterbox touch");
            v.zoomPan(x, y, x, y, .01f);
            require(v.x == 0 && v.y == 0 && v.extent == 1, "Zoom-out did not reset");
        }
    }

    private static void keyboard() throws ReflectiveOperationException {
        String names = "A B C D E F G H I J K L M N O P Q R S T U V W X Y Z 1 2 3 4 5 6 7 8 9 0 "
                + "F1 F2 F3 F4 F5 F6 F7 F8 F9 F10 F11 F12 ESCAPE SYSRQ BREAK SCROLL_LOCK "
                + "GRAVE MINUS EQUALS DEL TAB LEFT_BRACKET RIGHT_BRACKET BACKSLASH "
                + "CAPS_LOCK SEMICOLON APOSTROPHE ENTER SHIFT_LEFT COMMA PERIOD SLASH SHIFT_RIGHT "
                + "CTRL_LEFT META_LEFT ALT_LEFT SPACE ALT_RIGHT META_RIGHT MENU CTRL_RIGHT "
                + "INSERT MOVE_HOME PAGE_UP FORWARD_DEL MOVE_END PAGE_DOWN DPAD_UP DPAD_LEFT DPAD_DOWN DPAD_RIGHT "
                + "NUM_LOCK NUMPAD_DIVIDE NUMPAD_MULTIPLY NUMPAD_SUBTRACT NUMPAD_ADD NUMPAD_ENTER NUMPAD_DOT "
                + "NUMPAD_0 NUMPAD_1 NUMPAD_2 NUMPAD_3 NUMPAD_4 NUMPAD_5 NUMPAD_6 NUMPAD_7 NUMPAD_8 NUMPAD_9";
        Set<Integer> codes = new HashSet<>();
        for (String name : names.split(" ")) {
            int code = KeyEvent.class.getField("KEYCODE_" + name).getInt(null);
            int vk = RemoteInput.virtualKey(code);
            require(vk > 0 && codes.add(vk), "Unmapped or duplicate VK for " + name);
        }
        require(codes.size() == 104, "Incomplete keyboard");
        int iso = RemoteInput.virtualKey(KeyEvent.KEYCODE_BACKSLASH, 86);
        require(iso == 0xE2 && codes.add(iso), "ISO key beside Shift");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_BACKSLASH, 0) == 0xDC, "Ordinary backslash");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_BACKSLASH, 0x10C1) == 0xC1, "Brazilian ABNT_C1");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_BACKSLASH, 0x10DF) == 0xDF, "OEM_8");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_A, 0x10DF) == 0x41, "Unexpected scan");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_ALT_RIGHT, 0) == 0xA5, "Right Alt / AltGr");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_MOVE_HOME) == 0x24, "Home");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_MOVE_END) == 0x23, "End");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_NUMPAD_ENTER) == 0x10D, "Extended Enter");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_ENTER) == 0x0D, "Return");
        require(RemoteInput.virtualKey(KeyEvent.KEYCODE_BACK) == 0, "Android Back should remain local");
    }

    private static void motion() {
        RelativeMotion m = new RelativeMotion();
        Random random = new Random(1986);
        long now = 0;
        int x=0,y=0;
        for(int i=1;i<=20000;i++){
            int dx=random.nextInt(81)-40, dy=random.nextInt(81)-40;
            x+=dx;y+=dy;
            m.add(dx,dy);
            now+=4+random.nextInt(18);
            boolean click=i%20==0;
            if(m.pull(now,90,click)){x-=m.outX;y-=m.outY;}
            require(Math.abs(x)<=12 && Math.abs(y)<=12, "Excessive lead");
            if(click)require(x==0 && y==0,"Motion was not settled before click");
        }
        m.reset();
        m.add(10,-10);m.pull(5,70,false);
        m.add(10,-10);m.pull(10,70,false);
        require(m.outX==20 && m.outY==-20,"No compensation");
        require(m.pull(40,70,false) && m.outX==-10 && m.outY==10,"Compensation drift during rest");
    }

    public static void main(String[] args) throws Exception {
        motion();
        coordinates();
        keyboard();
        System.out.println("PASS: 20,000 motion samples, 10,000 viewport round trips and 104 US key codes plus ISO, ABNT and OEM_8");
    }
}
