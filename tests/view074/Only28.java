package bench;
import org.robolectric.pluginapi.Sdk;
import org.robolectric.plugins.DefaultSdkProvider;
import org.robolectric.internal.dependency.DependencyResolver;
import java.util.TreeMap;
@javax.annotation.Priority(1000)
public class Only28 extends DefaultSdkProvider {
    public Only28(DependencyResolver r){super(r);}
    @Override protected void populateSdks(TreeMap<Integer,Sdk> sdks){
        super.populateSdks(sdks);sdks.keySet().removeIf(v->v!=28);
    }
}
