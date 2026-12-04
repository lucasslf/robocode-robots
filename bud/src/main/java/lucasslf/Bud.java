package lucasslf;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import robocode.AdvancedRobot;
import robocode.Bullet;
import robocode.BulletHitBulletEvent;
import robocode.BulletHitEvent;
import robocode.HitByBulletEvent;
import robocode.HitRobotEvent;
import robocode.HitWallEvent;
import robocode.ScannedRobotEvent;
import robocode.util.Utils;

/**
 * Bud 1.0 — AI-built test robot for the AI ladder.
 *
 * Guess-factor gun (segmented by distance and enemy lateral velocity,
 * virtual-wave learning) plus wave-surfing movement (enemy fire
 * detection by energy drop, danger evaluated by simulating orbit
 * options until the wave arrives). 1v1 oriented.
 */
public class Bud extends AdvancedRobot {

    private static final int BINS = 47;
    private static final int MIDDLE = BINS / 2;

    // Gun stats: [distance segment][lateral-velocity segment][bin]
    private static final double[][][] gunStats = new double[3][3][BINS];
    // Surf stats: same segmentation from the enemy's point of view.
    private static final double[][][] surfStats = new double[3][3][BINS];

    static {
        // Prior: enemies tend to keep moving laterally; peak guess factor
        // grows with lateral-velocity segment. Learning overrides this.
        for (int d = 0; d < 3; d++) {
            for (int l = 0; l < 3; l++) {
                int center = MIDDLE + (l == 0 ? 0 : l == 1 ? 6 : 10);
                for (int i = 0; i < BINS; i++) {
                    double diff = i - center;
                    gunStats[d][l][i] = 2.0 / (diff * diff / 4 + 1);
                }
            }
        }
    }

    private final List<Wave> gunWaves = new ArrayList<Wave>();
    private final List<Wave> surfWaves = new ArrayList<Wave>();

    private double enemyX, enemyY, enemyHeading, enemyVelocity, enemyEnergy;
    private double prevEnemyEnergy = 100;
    private double lastLatVel;
    private boolean haveEnemy;

    private static class Wave {
        Point2D.Double origin;
        long fireTime;
        double bulletSpeed;
        double directAngle;
        int direction;
        double[][] stats; // [lat segment][bin] slice chosen at fire time
        int latSeg;

        double distanceTraveled(long time) {
            return (time - fireTime) * bulletSpeed;
        }
    }

    public void run() {
        setBodyColor(Color.DARK_GRAY);
        setGunColor(Color.ORANGE);
        setRadarColor(Color.ORANGE);
        setBulletColor(Color.ORANGE);
        setAdjustGunForRobotTurn(true);
        setAdjustRadarForGunTurn(true);
        setAdjustRadarForRobotTurn(true);
        prevEnemyEnergy = 100;
        haveEnemy = false;
        while (true) {
            if (!haveEnemy || getTime() - lastScanTime > 4) {
                setTurnRadarRightRadians(Double.POSITIVE_INFINITY);
            }
            execute();
        }
    }

    private long lastScanTime = -100;

    public void onScannedRobot(ScannedRobotEvent e) {
        lastScanTime = getTime();
        double absBearing = getHeadingRadians() + e.getBearingRadians();
        enemyX = getX() + Math.sin(absBearing) * e.getDistance();
        enemyY = getY() + Math.cos(absBearing) * e.getDistance();
        enemyHeading = e.getHeadingRadians();
        enemyVelocity = e.getVelocity();
        enemyEnergy = e.getEnergy();
        haveEnemy = true;

        double latVel = e.getVelocity() * Math.sin(e.getHeadingRadians() - absBearing);
        double advVel = e.getVelocity() * Math.cos(e.getHeadingRadians() - absBearing);

        // Radar lock: oscillate around the enemy.
        double radarTurn = Utils.normalRelativeAngle(absBearing - getRadarHeadingRadians());
        setTurnRadarRightRadians(radarTurn * 1.9);

        detectEnemyFire(e, absBearing, latVel);
        updateWaves();
        surf(absBearing, e.getDistance());
        aimAndFire(e, absBearing, latVel, advVel);

        lastLatVel = latVel;
        prevEnemyEnergy = enemyEnergy;
    }

    // ---- enemy fire detection -------------------------------------------

    private void detectEnemyFire(ScannedRobotEvent e, double absBearing, double latVel) {
        double energyDrop = prevEnemyEnergy - enemyEnergy;
        if (energyDrop > 0.09 && energyDrop <= 3.01 && e.getDistance() > 60) {
            // Our lateral velocity as the enemy sees it.
            double myLatVel = getVelocity() * Math.sin(getHeadingRadians() - absBearing);
            Wave w = new Wave();
            w.origin = new Point2D.Double(enemyX, enemyY);
            w.fireTime = getTime() - 1;
            w.bulletSpeed = 20 - 3 * energyDrop;
            w.directAngle = Math.atan2(getX() - enemyX, getY() - enemyY);
            w.direction = myLatVel >= 0 ? 1 : -1;
            w.stats = surfStats[distSeg(e.getDistance())];
            w.latSeg = latSeg(myLatVel);
            surfWaves.add(w);
        }
    }

    // ---- wave bookkeeping ------------------------------------------------

    private void updateWaves() {
        Point2D.Double me = new Point2D.Double(getX(), getY());
        Point2D.Double foe = new Point2D.Double(enemyX, enemyY);
        for (Iterator<Wave> it = gunWaves.iterator(); it.hasNext();) {
            Wave w = it.next();
            if (w.distanceTraveled(getTime()) > w.origin.distance(foe) - 18) {
                record(w, foe);
                it.remove();
            }
        }
        for (Iterator<Wave> it = surfWaves.iterator(); it.hasNext();) {
            Wave w = it.next();
            if (w.distanceTraveled(getTime()) > w.origin.distance(me) - 18) {
                record(w, me);
                it.remove();
            }
        }
    }

    private void record(Wave w, Point2D.Double target) {
        double angle = Math.atan2(target.x - w.origin.x, target.y - w.origin.y);
        double offset = Utils.normalRelativeAngle(angle - w.directAngle);
        double maxEscape = Math.asin(8.0 / w.bulletSpeed);
        double gf = clamp(offset / maxEscape, -1, 1) * w.direction;
        int bin = (int) Math.round((gf + 1) / 2 * (BINS - 1));
        for (int i = 0; i < BINS; i++) {
            double d = i - bin;
            w.stats[w.latSeg][i] += 1.0 / (d * d + 1);
        }
    }

    // ---- movement: wave surfing ------------------------------------------

    private void surf(double absBearing, double distance) {
        Wave wave = null;
        Point2D.Double me = new Point2D.Double(getX(), getY());
        for (Wave w : surfWaves) {
            if (w.distanceTraveled(getTime()) < w.origin.distance(me)) {
                wave = w;
                break;
            }
        }
        double orbitAngle = absBearing + Math.PI / 2;
        // Keep a preferred range when no wave is coming.
        double rangeAdjust = clamp((distance - 320) / 900.0, -0.45, 0.45);

        int bestDir = 1;
        double bestVel = 8;
        double bestDanger = Double.POSITIVE_INFINITY;
        for (int dir = -1; dir <= 1; dir += 2) {
            for (double maxVel : new double[] {8, 6, 3, 0}) {
                double danger = wave == null
                        ? Math.random() * 0.01
                        : danger(wave, dir, maxVel);
                // Mild preference for full speed and for closing/opening range.
                danger += (8 - maxVel) * 0.001 + Math.random() * 0.015;
                if (danger < bestDanger) {
                    bestDanger = danger;
                    bestDir = dir;
                    bestVel = maxVel;
                }
            }
        }

        // Fixed perpendicular heading; orbit direction is the sign of
        // travel along it, which is what the danger simulation models.
        double heading = wallSmooth(me, orbitAngle - rangeAdjust * bestDir, bestDir);
        setTurnRightRadians(Utils.normalRelativeAngle(heading - getHeadingRadians()));
        setAhead(bestDir * 100);
        setMaxVelocity(bestVel == 0 ? 0.1 : bestVel);
    }

    /** Simulate orbiting one way until the wave reaches us; return danger. */
    private double danger(Wave wave, int dir, double maxVel) {
        Point2D.Double pos = new Point2D.Double(getX(), getY());
        double heading = getHeadingRadians();
        double velocity = getVelocity();
        double absBearing = Math.atan2(enemyX - pos.x, enemyY - pos.y);
        for (int t = 0; t < 120; t++) {
            double orbit = absBearing + Math.PI / 2;
            orbit = wallSmooth(pos, orbit, dir);
            double turn = Utils.normalRelativeAngle(orbit - heading);
            double maxTurn = Math.toRadians(10 - 0.75 * Math.abs(velocity));
            heading += clamp(turn, -maxTurn, maxTurn);
            double target = dir * maxVel;
            boolean speedingUp = Math.abs(target) > Math.abs(velocity)
                    && Math.signum(target) == Math.signum(velocity == 0 ? target : velocity);
            velocity = approach(velocity, target, speedingUp ? 1 : 2);
            pos.x += Math.sin(heading) * velocity;
            pos.y += Math.cos(heading) * velocity;
            pos.x = clamp(pos.x, 18, getBattleFieldWidth() - 18);
            pos.y = clamp(pos.y, 18, getBattleFieldHeight() - 18);
            if (wave.distanceTraveled(getTime() + t) > wave.origin.distance(pos) - 18) {
                break;
            }
        }
        double angle = Math.atan2(pos.x - wave.origin.x, pos.y - wave.origin.y);
        double offset = Utils.normalRelativeAngle(angle - wave.directAngle);
        double maxEscape = Math.asin(8.0 / wave.bulletSpeed);
        double gf = clamp(offset / maxEscape, -1, 1) * wave.direction;
        int bin = (int) Math.round((gf + 1) / 2 * (BINS - 1));
        double danger = 0;
        for (int i = 0; i < BINS; i++) {
            double d = i - bin;
            danger += wave.stats[wave.latSeg][i] / (d * d + 1);
        }
        return danger;
    }

    private double wallSmooth(Point2D.Double pos, double heading, int dir) {
        double stick = 140;
        for (int i = 0; i < 40; i++) {
            double x = pos.x + Math.sin(heading) * stick;
            double y = pos.y + Math.cos(heading) * stick;
            if (x >= 18 && x <= getBattleFieldWidth() - 18
                    && y >= 18 && y <= getBattleFieldHeight() - 18) {
                break;
            }
            heading += dir * 0.05;
        }
        return heading;
    }

    // ---- gun: guess-factor targeting --------------------------------------

    private void aimAndFire(ScannedRobotEvent e, double absBearing, double latVel, double advVel) {
        double distance = e.getDistance();
        double power = distance < 250 ? 3.0
                : distance < 400 ? 2.0
                : distance < 600 ? 1.5 : 1.1;
        power = Math.min(power, Math.max(0.1, getEnergy() / 4));
        if (enemyEnergy < 12) {
            power = Math.min(3.0, Math.max(power, enemyEnergy / 4 + 0.1));
        }
        double bulletSpeed = 20 - 3 * power;

        double[] stats = gunStats[distSeg(distance)][latSeg(latVel)];
        int bestBin = MIDDLE;
        for (int i = 0; i < BINS; i++) {
            if (stats[i] > stats[bestBin]) {
                bestBin = i;
            }
        }
        double gf = (bestBin - MIDDLE) / (double) MIDDLE;
        int direction = latVel >= 0 ? 1 : -1;
        double maxEscape = Math.asin(8.0 / bulletSpeed);
        double aimAngle = absBearing + direction * gf * maxEscape;

        setTurnGunRightRadians(Utils.normalRelativeAngle(aimAngle - getGunHeadingRadians()));
        if (getGunHeat() == 0 && Math.abs(getGunTurnRemainingRadians()) < Math.atan(14.0 / distance)
                && distance < 750) {
            Bullet bullet = setFireBullet(power);
            if (bullet != null) {
                Wave w = new Wave();
                w.origin = new Point2D.Double(getX(), getY());
                w.fireTime = getTime();
                w.bulletSpeed = bulletSpeed;
                w.directAngle = absBearing;
                w.direction = direction;
                w.stats = gunStats[distSeg(distance)];
                w.latSeg = latSeg(latVel);
                gunWaves.add(w);
            }
        }
    }

    // ---- events ------------------------------------------------------------

    public void onHitByBullet(HitByBulletEvent e) {
        prevEnemyEnergy = enemyEnergy;
    }

    public void onBulletHit(BulletHitEvent e) {
        enemyEnergy = e.getEnergy();
        prevEnemyEnergy = enemyEnergy;
    }

    public void onBulletHitBullet(BulletHitBulletEvent e) {
        // Bullet clash can fake an energy drop; resync next scan.
        prevEnemyEnergy = enemyEnergy;
    }

    public void onHitRobot(HitRobotEvent e) {
        double absBearing = getHeadingRadians() + e.getBearingRadians();
        setTurnGunRightRadians(Utils.normalRelativeAngle(absBearing - getGunHeadingRadians()));
        if (getGunHeat() == 0) {
            setFire(3);
        }
        setBack(60);
    }

    public void onHitWall(HitWallEvent e) {
        setBack(40);
    }

    // ---- helpers -------------------------------------------------------------

    private static int distSeg(double distance) {
        return distance < 300 ? 0 : distance < 550 ? 1 : 2;
    }

    private static int latSeg(double latVel) {
        double a = Math.abs(latVel);
        return a < 2 ? 0 : a < 5 ? 1 : 2;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double approach(double v, double target, double step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }
}
