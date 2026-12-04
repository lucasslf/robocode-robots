package lucasslf;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import robocode.AdvancedRobot;
import robocode.Bullet;
import robocode.HitRobotEvent;
import robocode.ScannedRobotEvent;
import robocode.util.Utils;

/**
 * Hippo 1.0 — AI-built experiment with deliberately non-standard concepts.
 * No guess-factor stats gun, no wave surfing, no pattern matching:
 *
 * 1. Chaotic movement: orbit direction flips are driven by a logistic
 *    map (x = 3.99x(1-x)) advanced on each enemy shot, so the flip
 *    sequence is deterministic yet effectively unpredictable and never
 *    repeats. Speed and preferred range oscillate with golden-ratio
 *    (irrational) periods so they never phase-lock with the enemy's
 *    gun-heat cycle or segmentation.
 * 2. UCB bandit gun: each guess-factor bin is a bandit arm. Aiming
 *    picks the arm maximizing mean reward + exploration bonus
 *    (sqrt(ln(total)/pulls)), so early shots deliberately probe
 *    under-sampled angles for information, then exploitation takes
 *    over. Reward is how close the enemy actually was to the aimed
 *    bin when the virtual wave arrived.
 * 3. Phase-locked firing: shots are preferentially released as the
 *    enemy's lateral velocity crosses zero (direction change), when
 *    their future position is most constrained.
 */
public class Hippo extends AdvancedRobot {

    private static final int BINS = 31;
    private static final int MIDDLE = BINS / 2;
    private static final double PHI = 1.618033988749895;

    // Bandit arms per lateral-velocity sign: pulls and total reward.
    private static final double[][] pulls = new double[2][BINS];
    private static final double[][] reward = new double[2][BINS];
    private static double totalPulls;

    private final List<Wave> waves = new ArrayList<Wave>();

    private double chaos = 0.31415926;
    private int moveDir = 1;
    private double enemyEnergy = 100;
    private double prevEnemyEnergy = 100;
    private double prevLatVel;
    private long lastScanTime = -100;

    private static class Wave {
        Point2D.Double origin;
        long fireTime;
        double bulletSpeed;
        double directAngle;
        int direction;
        int arm;
        int side;
    }

    public void run() {
        setBodyColor(Color.MAGENTA);
        setGunColor(Color.CYAN);
        setRadarColor(Color.CYAN);
        setBulletColor(Color.MAGENTA);
        setAdjustGunForRobotTurn(true);
        setAdjustRadarForGunTurn(true);
        setAdjustRadarForRobotTurn(true);
        prevEnemyEnergy = 100;
        // Reseed chaos per round from the clock so rounds differ.
        chaos = 0.1 + 0.8 * Math.abs(Math.sin(getTime() * PHI + hashCode()));
        while (true) {
            if (getTime() - lastScanTime > 4) {
                setTurnRadarRightRadians(Double.POSITIVE_INFINITY);
            }
            execute();
        }
    }

    public void onScannedRobot(ScannedRobotEvent e) {
        lastScanTime = getTime();
        double absBearing = getHeadingRadians() + e.getBearingRadians();
        double enemyX = getX() + Math.sin(absBearing) * e.getDistance();
        double enemyY = getY() + Math.cos(absBearing) * e.getDistance();
        enemyEnergy = e.getEnergy();
        double latVel = e.getVelocity() * Math.sin(e.getHeadingRadians() - absBearing);

        double radarTurn = Utils.normalRelativeAngle(absBearing - getRadarHeadingRadians());
        setTurnRadarRightRadians(radarTurn * 1.9);

        // Enemy fired? Advance the logistic map; flip if it says so.
        double drop = prevEnemyEnergy - enemyEnergy;
        if (drop > 0.09 && drop <= 3.01) {
            chaos = 3.99 * chaos * (1 - chaos);
            if (chaos < 0.38) {
                moveDir = -moveDir;
            }
        }
        prevEnemyEnergy = enemyEnergy;

        updateWaves(enemyX, enemyY);
        move(absBearing, e.getDistance());
        aimAndFire(e, absBearing, latVel);
        prevLatVel = latVel;
    }

    private void move(double absBearing, double distance) {
        // Irrational-period oscillations: speed and range never repeat
        // in phase with any fixed enemy cycle.
        double t = getTime();
        double speed = 6.8 + 1.2 * Math.sin(t * 0.021 * PHI);
        double preferredRange = 380 + 150 * Math.sin(t * 0.0073 * PHI);
        double rangeAdjust = clamp((distance - preferredRange) / 800.0, -0.5, 0.5);

        Point2D.Double me = new Point2D.Double(getX(), getY());
        double heading = absBearing + Math.PI / 2 - rangeAdjust * moveDir;
        heading = wallSmooth(me, heading, moveDir);
        setTurnRightRadians(Utils.normalRelativeAngle(heading - getHeadingRadians()));
        setAhead(moveDir * 100);
        setMaxVelocity(Math.max(5.0, speed));
    }

    private double wallSmooth(Point2D.Double pos, double heading, int dir) {
        double stick = 150;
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

    private void aimAndFire(ScannedRobotEvent e, double absBearing, double latVel) {
        double distance = e.getDistance();
        double power = distance < 250 ? 2.8 : distance < 450 ? 2.0 : 1.4;
        power = Math.min(power, Math.max(0.1, getEnergy() / 5));
        double bulletSpeed = 20 - 3 * power;

        int side = latVel >= 0 ? 1 : 0;
        int arm = chooseArm(side);
        double gf = (arm - MIDDLE) / (double) MIDDLE;
        int direction = latVel >= 0 ? 1 : -1;
        double maxEscape = Math.asin(8.0 / bulletSpeed);
        double aimAngle = absBearing + direction * gf * maxEscape;
        setTurnGunRightRadians(Utils.normalRelativeAngle(aimAngle - getGunHeadingRadians()));

        boolean phaseLock = Math.signum(latVel) != Math.signum(prevLatVel)
                || Math.abs(latVel) < 1.5;
        boolean aligned = Math.abs(getGunTurnRemainingRadians())
                < Math.atan(16.0 / distance);
        if (getGunHeat() == 0 && aligned && distance < 720) {
            if (!phaseLock && distance >= 220) {
                power = Math.max(0.6, power - 0.7);
                bulletSpeed = 20 - 3 * power;
            }
            Bullet bullet = setFireBullet(power);
            if (bullet != null) {
                Wave w = new Wave();
                w.origin = new Point2D.Double(getX(), getY());
                w.fireTime = getTime();
                w.bulletSpeed = bulletSpeed;
                w.directAngle = absBearing;
                w.direction = direction;
                w.arm = arm;
                w.side = side;
                waves.add(w);
                pulls[side][arm]++;
                totalPulls++;
            }
        }
    }

    private int chooseArm(int side) {
        int best = MIDDLE;
        double bestScore = -1;
        for (int i = 0; i < BINS; i++) {
            double mean = pulls[side][i] == 0 ? 0.5
                    : reward[side][i] / pulls[side][i];
            double bonus = Math.sqrt(Math.log(totalPulls + 2) / (pulls[side][i] + 1));
            // Slight prior toward forward guess factors.
            double prior = 0.25 * Math.exp(-Math.pow(i - (MIDDLE + 7), 2) / 50.0);
            double score = mean + 0.18 * bonus + prior;
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private void updateWaves(double enemyX, double enemyY) {
        Point2D.Double foe = new Point2D.Double(enemyX, enemyY);
        for (Iterator<Wave> it = waves.iterator(); it.hasNext();) {
            Wave w = it.next();
            double traveled = (getTime() - w.fireTime) * w.bulletSpeed;
            if (traveled > w.origin.distance(foe) - 18) {
                double angle = Math.atan2(foe.x - w.origin.x, foe.y - w.origin.y);
                double offset = Utils.normalRelativeAngle(angle - w.directAngle);
                double maxEscape = Math.asin(8.0 / w.bulletSpeed);
                double gf = clamp(offset / maxEscape, -1, 1) * w.direction;
                int actualBin = (int) Math.round((gf + 1) / 2 * (BINS - 1));
                double d = actualBin - w.arm;
                reward[w.side][w.arm] += 1.0 / (d * d / 4 + 1);
                it.remove();
            }
        }
    }

    public void onHitRobot(HitRobotEvent e) {
        double absBearing = getHeadingRadians() + e.getBearingRadians();
        setTurnGunRightRadians(Utils.normalRelativeAngle(absBearing - getGunHeadingRadians()));
        if (getGunHeat() == 0) {
            setFire(3);
        }
        moveDir = -moveDir;
        setBack(60);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
