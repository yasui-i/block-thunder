package net.block_thunder.client.render;

import java.util.List;
import org.joml.Vector3f;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;

/** One continuous sheet through the original bows. Each cross section goes
 * from the left sill to the right. Shared edges prevent gaps and double tint. */
final class CanopyShell {
    private CanopyShell() {}

    static void carrier(List<Face> panes) {
        loft(panes,
            section(2.56f,42.1f,-100, 6.4f,38.9f,-98.34f,37,-98),
            section(2.56f,52.2f,-82.6f, 6.4f,48.5f,-80.9f,42.6f,-80.1f),
            section(2.55f,54.5f,-74.5f, 6.4f,50.3f,-74.2f,43.5f,-73.4f),
            section(2.5f,53.2f,-65.6f, 6.4f,49.4f,-66,44.6f,-65),
            section(2.5f,51.4f,-52.4f, 6.4f,47.3f,-53,46.2f,-52));
    }

    static void j10(List<Face> panes) {
        loft(panes,
            section(1.84f,39.84f,-57.83f, 4.44f,37.48f,-56.73f,33.86f,-55.04f),
            section(1.84f,45.74f,-45.05f, 4.44f,43.3f,-44,38.6f,-43),
            section(1.84f,47.72f,-35.74f, 4.44f,45.15f,-35.7f,40.17f,-36.07f),
            section(1.84f,46.94f,-17.98f, 4.44f,44.34f,-18.09f,39.4f,-18.31f));
    }

    private static Vertex[] section(float x,float y,float z,float side,float sy,float sz,float sill,float end) {
        var row=new Vertex[6];
        for(int s:new int[]{-1,1}) {
            int n=s<0?0:5;
            row[n]=point(s*side,sill,end,s,0);
            row[n-s]=point(s*side,sy,sz,s,1);
            row[n-2*s]=point(s*x,y,z,s,2);
        }
        return row;
    }

    private static Vertex point(float x,float y,float z,int side,int slope) {
        return new Vertex(new Vector3f(x,y,z).mul(1f/16),
            new Vector3f(side*(2-slope),slope,0).normalize(),0,0);
    }

    private static void loft(List<Face> out,Vertex[]... rows) {
        for(int i=1;i<rows.length;i++)for(int j=1;j<rows[i].length;j++)
            out.add(new Face(rows[i-1][j-1],rows[i][j-1],rows[i][j],rows[i-1][j]));
    }
}
