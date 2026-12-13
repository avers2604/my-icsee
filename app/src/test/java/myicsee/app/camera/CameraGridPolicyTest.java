package myicsee.app.camera;
import org.junit.Test;
import static org.junit.Assert.*;
public class CameraGridPolicyTest {
    @Test public void pagesNeverSelectEmptyCell(){
        assertEquals(4,CameraGridPolicy.pageStart(7,6,4));
        assertEquals(6,CameraGridPolicy.cell(7,6,4,2));
        assertEquals(-1,CameraGridPolicy.cell(7,6,4,3));
        assertEquals(-1,CameraGridPolicy.pageTarget(7,6,4,1));
        assertEquals(0,CameraGridPolicy.pageTarget(7,6,4,-1));
        assertEquals(4,CameraGridPolicy.pageTarget(8,2,4,1));
        assertEquals(-1,CameraGridPolicy.pageStart(8,8,4));
        assertEquals(-1,CameraGridPolicy.pageStart(8,0,3));
    }
    @Test public void letterboxesBothOrientations(){
        assertArrayEquals(new int[]{640,360},CameraGridPolicy.fit(640,480,16.0/9));
        assertArrayEquals(new int[]{360,360},CameraGridPolicy.fit(640,360,1));
        assertArrayEquals(new int[]{0,0},CameraGridPolicy.fit(0,360,1));
        assertArrayEquals(new int[]{640,360},CameraGridPolicy.fit(640,360,Double.NaN));
    }
}
