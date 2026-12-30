package android.content;
import java.util.*;
public class Context {
    public static final Map<Integer,String> strings=new HashMap<>();
    public String getString(int id){return Objects.requireNonNull(strings.get(id),"resource "+id);}
}
