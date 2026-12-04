package lucasslf.wavesurfing.buffer;

import lucasslf.wavesurfing.EnemyWave;

public abstract class SurfBuffer {

	
	private int weight;

	public abstract SegmentedBuffer getSegmentedBuffer(int...args);
	
	
	public abstract void setSegmentationOn(EnemyWave wave);
	
	
	
	public SurfBuffer(int weight) {
		super();
		this.weight = weight;
	}





	public double getWeight() {
		return weight;
	}

	
	
	
		
	
	
}
