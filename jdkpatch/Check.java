import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;

/** Run on the patched JVM: the new HashMap is in place, and LinkedHashMap overrides all of it that touches storage. */
public class Check {
    public static void main(String[] args) throws Exception {
        List<String> fields = new ArrayList<>();
        for (Field f : HashMap.class.getDeclaredFields())
            fields.add(f.getName());
        if (!fields.contains("meta") || !fields.contains("cells") || fields.contains("table"))
            throw new AssertionError("java.util.HashMap is not the new one: " + fields);
        for (Method m : HashMap.class.getDeclaredMethods()) {
            int mod = m.getModifiers();
            if (!Modifier.isPublic(mod) || Modifier.isStatic(mod) || m.isSynthetic())
                continue;
            if (m.getName().equals("size") || m.getName().equals("isEmpty") || m.getName().equals("clone"))
                continue; // size is shared; clone is HashMap's, with the internalCloneFrom hook
            LinkedHashMap.class.getDeclaredMethod(m.getName(), m.getParameterTypes());
        }
        System.out.println("java.util.HashMap is the new one (fields meta and cells); LinkedHashMap overrides its public methods");
    }
}
