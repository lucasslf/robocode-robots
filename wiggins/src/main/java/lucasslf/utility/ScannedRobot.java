package lucasslf.utility;

import java.awt.geom.Point2D;

public class ScannedRobot {
	public String name = "";
	public double energy = 0;
	public double bearing = 0;
	public long time = 0;
	public double velocity = 0;
	public double deltaBearing =0;
	public Point2D position = new Point2D.Double();

	@Override
	public String toString() {
		return name + " " + time + " "+position.getX()+","+position.getY()+" " + energy + " " + bearing;
	}

}
