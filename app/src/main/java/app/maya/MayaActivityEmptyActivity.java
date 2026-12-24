package app.maya;

/**
 * Maya's Activity screen when nothing has been done yet ({@code ActivityEmpty} from the approved
 * designs). It is the same Activity screen forced into its empty state, so both screens stay in step.
 */
public class MayaActivityEmptyActivity extends MayaActivityActivity {
    @Override
    protected boolean forceEmpty() {
        return true;
    }
}
