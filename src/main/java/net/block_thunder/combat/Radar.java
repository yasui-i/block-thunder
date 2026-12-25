package net.block_thunder.combat;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.missile.HeatSearch;
import net.block_thunder.missile.MissileCard;
import net.block_thunder.radar.ScanFrame;
import net.block_thunder.world.AircraftScenery;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.*;

import static net.block_thunder.network.FlightNetwork.*;

public final class Radar {
    private static final int[] WIDTHS = {70, 70, 30}, HEIGHTS = {30, 15, 15};
    private static final int[] RANGES = {19000, 37000, 74000, 148000};
    private static final int[] J16_WIDTHS = {70, 30, 70}, J16_HEIGHTS = {15, 15, 30};
    private static final int[] J16_RANGES = {20000, 40000, 80000, 150000, 300000};
    // N035E TWS. Width in the sensor table is a half-angle. Five bars
    // per pass, vertical extents rounded to whole degrees on the scope.
    private static final int[] SU_WIDTHS={60,30,120}, SU_HEIGHTS={8,10,9};
    private static final int[] SU_RANGES={25000,50000,100000,200000,300000,350000};
    private static final int J16_DEFAULT_SCALE = 1;
    private static final int HELMET_RANGE = 18_000;
    private static final int MEMORY_TIME = 60, REQUIRED = 12;
    private static final int ACTIONS = RADAR | MODE | CYCLE | LOCK | UNLOCK | FIRE | ARC | RANGE | CENTER | WEAPON | CLOSE_MODE | SENSOR | GROUP | IFF;
    private static final int SLEW = UP | DOWN | LEFT | RIGHT;

    private final Airframe airframe;
    private final int limit,verticalLimit;
    private final int[] widths, heights, ranges;

    public Radar(Airframe airframe) {
        this.airframe = airframe;
        limit = airframe.radarLimit();
        verticalLimit=airframe.elevationLimit();
        // Full display widths. Typhoon uses a separate, configurable electronic sweep.
        if(airframe.euroDelta()) {
            boolean france=airframe==Airframe.RAFALE;
            widths=france?new int[]{70,30,70,140}:new int[]{90,60,30,120,180};
            heights=france?new int[]{16,16,32,16}:new int[]{30,16,24,12,8};
            ranges=france?new int[]{37000,74000,148000,185000}:new int[]{37000,74000,148000,296000,18500};
            return;
        }
        boolean su=airframe==Airframe.SU30SM2;
        widths = su ? SU_WIDTHS : airframe.metricRadar() ? J16_WIDTHS : WIDTHS;
        heights = su ? SU_HEIGHTS : airframe.metricRadar() ? J16_HEIGHTS : HEIGHTS;
        ranges = su ? SU_RANGES : airframe.metricRadar() ? J16_RANGES : RANGES;
    }

    private int searchMode = OFF, arc, scale, buttons;
    private float centerX, centerY, cursorAz;
    private boolean cursorMoved, cursorCapture;
    private int cursorKeys, cursorRange=-1;
    private boolean irst, esm, showFriends, pulse;
    public void cursor(int keys) { cursorKeys|=keys & (FARTHER|NEARER); }
    private boolean passive() { return esm || irst; }
    private boolean emitting() { return active() && !passive(); }
    private int sensors() {
        return (esm?ESM:irst?IRST:0) | (showFriends?SHOW_FRIENDS:0) | (pulse?PD:0);
    }
    private boolean tracking, armed, irCue;
    private boolean esa() {
        return airframe.electronicScan() && emitting() && searchMode==SEARCH && !pulse;
    }
    private boolean inElevation(float elevation) {
        return Math.abs(elevation-centerY)<=height()*.5f;
    }
    // Revisit known tracks to the sides only, within the current elevation bars.
    private boolean revisit(ScanFrame.Angles a) {
        return esa() && inElevation(a.el()) &&
            (airframe!=Airframe.SU30SM2 || Math.abs(a.az()-centerX)<=60);
    }
    private final Set<UUID> ammoTracks=new HashSet<>();
    private UUID selected, inhibit, infrared, armedTrack;
    private Combat.Ammo selectedAmmo;
    private List<Combat.Ammo> missileReturns=List.of();
    private UUID designation() { return selectedAmmo==null?selected:selectedAmmo.id(); }
    private SearchState suspended;
    private record SearchState(float x, float y, UUID selected, Echo last) {}
    private int stable, irStable;
    private long armedAt, lostAt = -1;
    private Vec3 lastHeat;
    private long helmetUntil, cycleUntil, nextFire, nextScan, messageUntil;
    private int message;
    private final Map<UUID, Echo> memory = new LinkedHashMap<>();
    private final Set<UUID> live = new HashSet<>();
    private final Map<UUID, Warning> warnings = new HashMap<>();

    public void request(int flags) { buttons |= flags & (ACTIONS | SLEW); }

    public void start() {
        reset();
        arc = airframe==Airframe.F15EX ? 1 : 0;
        scale = airframe.euroDelta()?0:airframe.metricRadar() || airframe==Airframe.F15EX ? J16_DEFAULT_SCALE : 0;
        switchMode(SEARCH);
    }

    public void reset() {
        switchMode(OFF);
        disarm();
        buttons = message = cursorKeys = 0;
        irst=esm=showFriends=pulse=false;
        messageUntil = 0;
        warnings.clear();
    }

    private void switchMode(int mode) {
        if (mode == OFF) suspended = null;
        else if (searchMode == SEARCH && mode != SEARCH)
            suspended = new SearchState(centerX,centerY,selected,memory.get(selected));
        searchMode = mode;
        tracking = false;
        selected = inhibit = null;
        selectedAmmo=null;
        missileReturns=List.of();
        stable = 0;
        helmetUntil = cycleUntil = -1;
        cursorAz = centerX = centerY = 0;
        cursorMoved = cursorCapture = false;
        cursorRange=-1;
        ammoTracks.clear();
        memory.clear();
        live.clear();
        if (mode == SEARCH && suspended != null) {
            center(suspended.x, suspended.y);
            selected = suspended.selected;
            if (selected != null && suspended.last != null) memory.put(selected,suspended.last);
            suspended = null;
        }
        nextScan = 0;
    }

    // Keep -1 internally until a pilot or selected contact positions the bars.
    // This lets the untouched cursor follow the scale without changing first-target selection.
    private int cursorDistance() {
        return cursorRange<0 ? airframe.radarCursorStart(range()) : cursorRange;
    }

    private void cancel(boolean manual) {
        if (manual && searchMode==DOGFIGHT && selectedAmmo!=null) inhibit=selectedAmmo.id();
        selectedAmmo=null;
        if (manual && searchMode == DOGFIGHT && selected!=null) inhibit = selected;
        if (tracking && searchMode == SEARCH && selected != null && memory.containsKey(selected)) {
            tracking = false;
            stable = 0;
            nextScan = 0;
            return;
        }
        tracking = false;
        selected = null;
        stable = 0;
        helmetUntil = cycleUntil = -1;
        nextScan = 0;
    }

    // The search mode is retained during single-target tracking. Use the same
    // slant range for acquisition, continued tracking and the displayed scale.
    private int range() {
        return switch (searchMode) {
            case HELMET -> HELMET_RANGE;
            case SEARCH -> ranges[scale];
            default -> airframe.euroDelta()?18500:ranges[0];
        };
    }
    private int width() { return searchMode == HELMET ? 3 : searchMode == DOGFIGHT ? 5 : widths[arc]; }
    private int height() { return searchMode == SEARCH ? heights[arc] : width(); }
    private boolean inScope(ScanFrame.Angles a) { return Math.abs(a.az()) <= limit && Math.abs(a.el()) <= verticalLimit; }
    boolean active() { return searchMode != OFF; }
    boolean sees(UUID id) { return emitting() && live.contains(id); }

    private void center(float az, float el) {
        float x = limit - widths[arc] * .5f, y = verticalLimit - heights[arc] * .5f;
        centerX = Mth.clamp(az, -x, x);
        centerY = Mth.clamp(el, -y, y);
    }

    private void inputs(int keys, long now) {
        cursorMoved=false;
        int cursor=cursorKeys;
        cursorKeys=0;
        if ((keys & RADAR)!=0) switchMode(active()?OFF:SEARCH);
        if ((keys & (SENSOR | GROUP | IFF))!=0) {
            if ((keys & GROUP)!=0) esm=!esm;
            if ((keys & SENSOR)!=0) { esm=false; irst=!irst; }
            if ((keys & IFF)!=0) showFriends=!showFriends;
            suspended=null;
            switchMode(searchMode);
        }
        if (!active()) return;
        if ((keys & UNLOCK) != 0 || tracking && (keys & LOCK) != 0) {
            cancel(true);
            if ((keys & UNLOCK) != 0) {
                selected = null;
                cursorCapture = false;
            }
            return;
        }
        if ((keys & CLOSE_MODE)!=0) {
            int next=searchMode==SEARCH ? DOGFIGHT : searchMode==DOGFIGHT ? HELMET : SEARCH;
            if(next==SEARCH) pulse=false;
            switchMode(next);
            cancel(false);
            center(0,0);
        } else if ((keys & MODE)!=0 && searchMode==SEARCH) {
            pulse=!pulse;
            switchMode(SEARCH);
        }
        if (tracking) return;
        if (searchMode == HELMET && (keys & LOCK) != 0 && now >= helmetUntil) helmetUntil = now + 8;
        if (searchMode != SEARCH) return;
        if ((keys & RANGE) != 0) {
            scale=(scale+1)%ranges.length;
            cursorRange=Math.min(cursorRange,airframe.radarCoverage(range()));
        }
        cursorMoved=cursor!=0 || (keys & (LEFT | RIGHT | CENTER))!=0;
        if(cursorMoved) {
            cursorCapture=!pulse;
            if (pulse) cancel(false);
            cursorRange=cursorDistance();
        }
        if (cursor!=0) {
            int step=((cursor&FARTHER)!=0?1:0)-((cursor&NEARER)!=0?1:0);
            cursorRange=Mth.clamp(cursorRange+step*range()/RANGE_STEPS,0,airframe.radarCoverage(range()));
        }
        if ((keys & ARC) != 0) arc = (arc + 1) % widths.length;
        if ((keys & (UP | DOWN))!=0 && !cursorMoved) cancel(false);
        if ((keys & (SLEW | CENTER)) != 0) {
            int x = ((keys & RIGHT) != 0 ? 1 : 0) - ((keys & LEFT) != 0 ? 1 : 0);
            int y = ((keys & UP) != 0 ? 1 : 0) - ((keys & DOWN) != 0 ? 1 : 0);
            float step = slewStep(x,y);
            if ((keys & CENTER) != 0) {
                cursorAz=0;
                cursorRange=airframe.radarCursorStart(range());
            }
            else cursorAz=Mth.clamp(cursorAz+step*x,-limit,limit);
            center(cursorAz,centerY+step*y);
        }
        center(centerX, centerY);
        if ((keys & CYCLE) != 0) {
            cursorCapture=false;
            cycleUntil = now + 4;
        }
    }

    // Search only. No designation, weapon requests or synthetic player.
    void trainingSweep(ServerLevel level,Aircraft self,List<Aircraft> planes) {
        long now=level.getGameTime();
        if(now<nextScan)return;
        scan(level,self,planes,List.of(),now,false,null);
        nextScan=now+2;
    }

    void tick(ServerLevel level, Aircraft self, List<Aircraft> planes, Combat combat, List<Combat.Ammo> ammo, ServerPlayer pilot) {
        long now = level.getGameTime();
        int keys = buttons;
        buttons = 0;
        boolean previouslyTracking = tracking;
        if ((keys & WEAPON) != 0 && self.changeStore()) {
            disarm();
            messageUntil = 0;
            selectionChanged(self);
        }
        boolean movingCursor=cursorKeys!=0;
        inputs(keys, now);
        if (active() && (movingCursor || tracking || armed || now >= nextScan || (keys & (ACTIONS | SLEW)) != 0)) {
            scan(level, self, planes, ammo, now, !previouslyTracking && (keys & LOCK) != 0,pilot);
            nextScan = now + 2;
        }
        boolean ir = self.infrared();
        boolean ammoLink=selectedAmmo!=null && selectedAmmo.active() && emitting() && missileReturns.contains(selectedAmmo)
            && (tracking || searchMode==SEARCH && !pulse);
        boolean linked = ammoLink || selected != null && link(selected)!=null
            && level.getEntity(selected) instanceof Aircraft contact && eligible(self,contact);
        stable = linked ? Math.min(REQUIRED, stable + 1) : 0;
        // A live single-target lock or a confirmed TWS track can cue a radar
        // missile. Neither a search return nor a remembered track is enough.
        boolean radarLock = linked && (tracking || stable == REQUIRED);
        if (self.grounded() || self.stores()==0 || (keys & UNLOCK)!=0
            || armed && (!ir || armedTrack!=null) && (!radarLock || !Objects.equals(designation(),armedTrack))) disarm();
        boolean pressed = (keys & FIRE) != 0;
        if (pressed && self.stores()==0) { report(2,now); return; }
        if (pressed && !ir && !radarLock) {
            messageUntil = 0;
            self.notifyPilot(Cue.RADAR_REQUIRED);
            return;
        }
        if (pressed && self.grounded()) { report(1,now); return; }
        if (pressed && !armed) {
            armed = true;
            // Pin the designation on arming so a second, closer heat source
            // cannot steal an intended long-range launch.
            armedTrack = !ir || canCue(self,radarLock) ? designation() : null;
            armedAt = now;
            if (!ir) self.notifyPilot(Cue.RADAR_SEEKER_ON);
            messageUntil = 0;
            pressed = false;
        }
        if (!armed) return;
        if (ir) {
            if(armedTrack!=null && !canCue(self,radarLock))armedTrack=null;
            if(armedTrack==null && infrared==null && lostAt<0 && canCue(self,radarLock))armedTrack=selected;
            if (lostAt>=0 && now-lostAt>=40) { lostAt=-1; lastHeat=null; }
            if (lostAt<0 && now-armedAt>=10) {
                Aircraft contact = armedTrack==null ? heatContact(level,self,planes) :
                    level.getEntity(armedTrack) instanceof Aircraft a && canSeeHeat(self,a,infrared!=null)
                        && Combat.clearTerrain(level,self.sensorPosition(),a.sensorPosition()) ? a : null;
                if (contact!=null) {
                    infrared = contact.getUUID();
                    armedTrack = null; // The passive seeker can now hold this contact independently.
                    lastHeat = contact.sensorPosition();
                    irStable = REQUIRED;
                    if (message==1) messageUntil=0;
                } else if (infrared!=null) loseHeat(now);
            }
            irCue=infrared==null && lostAt<0 && armedTrack!=null && radarLock && stable==REQUIRED && now-armedAt>=10
                && memory.get(armedTrack).pos().distanceToSqr(self.sensorPosition())<=Mth.square((double)seekerCard(self).distance());
        }
        if (!pressed) return;
        int firedSlot=self.nextStore();
        if (firedSlot<0) { report(2,now); return; }
        double maxDistanceSq=Mth.square((double)MissileFlight.range(self.missileModel(firedSlot)));
        if (!ir && ammoLink) {
            if (stable<REQUIRED) report(1,now);
            else if (self.sensorPosition().distanceToSqr(selectedAmmo.pos())>maxDistanceSq) report(4,now);
            else if (now >= nextFire && combat.launchAtAmmo(self,selectedAmmo)) launched(self,now,firedSlot);
            return;
        }
        boolean directHeat=ir && !irCue;
        UUID aim = directHeat ? infrared : selected;
        Aircraft target = aim != null && level.getEntity(aim) instanceof Aircraft a ? a : null;
        if (target == null || !(directHeat ? canSeeHeat(self,target,true) : eligible(self,target)) || (directHeat ? irStable : stable) < REQUIRED
            || !directHeat && link(aim)==null || !Combat.clearTerrain(level,self.sensorPosition(),target.sensorPosition())) {
            report(1,now);
        } else if (self.distanceToSqr(target) > maxDistanceSq) {
            report(4,now);
        } else if (now >= nextFire && combat.launch(self,target)) {
            launched(self,now,firedSlot);
        }
    }

    private boolean canCue(Aircraft self,boolean radarLock) {
        int slot=self.nextStore();
        return radarLock && selected!=null && slot>=0 && Trail.linkedHeat(self.missileModel(slot));
    }

    boolean remoteHeat(UUID id) { return irCue && id.equals(armedTrack); }

    private void launched(Aircraft self,long now,int firedSlot) {
        disarm();
        nextFire=now+8;
        messageUntil=0;
        if (self.nextStore()>=0 && self.missileModel(self.nextStore())!=self.missileModel(firedSlot)) selectionChanged(self);
    }

    private void loseHeat(long now) {
        lostAt = now;
        infrared = null;
        irStable = 0;
    }

    private void disarm() {
        irCue=false;
        armed = false;
        armedTrack = null;
        armedAt = 0;
        lastHeat = null;
        loseHeat(-1);
    }

    // Only the currently designated live track is transmitted. A remembered
    // blip or another target selected after launch never updates this shot.
    Echo link(UUID id) {
        return id.equals(selected) && sees(id) && (tracking || searchMode==SEARCH && !pulse) ? memory.get(id) : null;
    }

    boolean linksAmmo(Combat.Ammo target) {
        return emitting() && target.equals(selectedAmmo) && (tracking || searchMode==SEARCH && !pulse)
            && missileReturns.contains(target);
    }

    private void selectionChanged(Aircraft self) {
        if (self.getFirstPassenger() instanceof ServerPlayer pilot)
            PacketDistributor.sendToPlayer(pilot, new Feedback(self.getId(), Cue.SELECTED, self.nextStore()));
    }

    void destroyed(UUID id, long now) {
        live.remove(id);
        memory.remove(id);
        if (id.equals(armedTrack)) disarm();
        if (id.equals(designation())) cancel(false);
        if (id.equals(infrared)) loseHeat(now);
        if (suspended != null && id.equals(suspended.selected)) suspended = null;
    }

    private static boolean eligible(Aircraft a, Aircraft b) {
        if (a == b || b.grounded() || !b.isAlive()) return false;
        var pilot = a.getFirstPassenger();
        var other = b.getFirstPassenger();
        return pilot == null || other == null || !pilot.isAlliedTo(other);
    }

    private static MissileCard seekerCard(Aircraft self) {
        int slot=self.nextStore();
        return slot>=0 && self.shortRange(slot)?MissileCard.limits(self.missileModel(slot)):MissileCard.PL8B;
    }

    private static boolean canSeeHeat(Aircraft self, Aircraft other, boolean maintaining) {
        if (other==self || !other.isAlive() || other.grounded()
                || other.countermeasures.hot(other,self.sensorPosition(),self.level().getGameTime())) return false;
        Vec3 offset = other.sensorPosition().subtract(self.sensorPosition());
        if (!HeatSearch.contains(self.getLookAngle(),offset,maintaining)) return false;
        double range = seekerCard(self).heatRange(offset,other);
        return offset.lengthSqr()<=range*range;
    }

    // Search the entire nose-mounted seeker cone. A camera pan or zoom must
    // never create or break a track. Keep the first valid lock until it is lost.
    private Aircraft heatContact(ServerLevel level, Aircraft self, List<Aircraft> planes) {
        Vec3 pos=self.sensorPosition();
        if (infrared!=null) {
            if (level.getEntity(infrared) instanceof Aircraft a && canSeeHeat(self,a,true)
                && Combat.clearTerrain(level,pos,a.sensorPosition())) return a;
            return null;
        }
        Vec3 forward=self.getLookAngle();
        Aircraft best=null;
        double score=-1;
        for (Aircraft other : planes) {
            if (!canSeeHeat(self,other,false)) continue;
            Vec3 delta=other.sensorPosition().subtract(pos);
            double alignment=forward.dot(delta.normalize());
            // Prefer centered returns. For similar angles, favor the nearer or
            // afterburning aircraft. Cursor position never gates acquisition.
            double candidate=alignment+.04*(other.afterburning()?1:0)-.04*delta.length()/seekerCard(self).rearCapture();
            if (candidate<=score || !Combat.clearTerrain(level,pos,other.sensorPosition())) continue;
            best=other;
            score=candidate;
        }
        return best;
    }

    private boolean detected(Aircraft self,Aircraft other,Vec3 delta) {
        if (delta.lengthSqr()>Mth.square((double)airframe.radarCoverage(range()))) return false;
        // ESM only sees broadcasting aircraft. IRST is independent of the missile seeker.
        if (esm) return other.radar.emitting();
        if (irst) return delta.lengthSqr()<=(double)VISUAL_RANGE*VISUAL_RANGE;
        if (other.countermeasures.foil(other,self.sensorPosition(),self.level().getGameTime()))return false;
        // Narrow PD modes can lose the track independently of the missile.
        return searchMode==SEARCH && !pulse || !Countermeasures.crossing(self.sensorPosition(),other);
    }

    private List<Combat.Ammo> scanAmmo(ServerLevel level,Vec3 origin,ScanFrame frame,ScanFrame sight,List<Combat.Ammo> candidates) {
        if (!emitting() || candidates.isEmpty()) return List.of();
        int max=airframe.radarCoverage(range());
        var hits=new ArrayList<Combat.Ammo>();
        for (var m:candidates) {
            if (!m.active()) continue;
            Vec3 d=m.pos().subtract(origin);
            if (d.lengthSqr()>(double)max*max) continue;
            var a=tracking?frame.angles(d,0,0,0,0):frame.angles(d,centerX,centerY,width(),height());
            if (!inScope(a)) continue;
            boolean scanned=searchMode==SEARCH ? a.inside(centerX,centerY,width(),height()) : sight.captures(d,width());
            if(!scanned && !(tracking && m.equals(selectedAmmo)) && !(revisit(a) && ammoTracks.contains(m.id())))continue;
            if (Combat.clearTerrain(level,origin,m.pos())) hits.add(m);
        }
        return hits;
    }

    private record Candidate(UUID id,Vec3 pos,Combat.Ammo ammo) {}

    private void scan(ServerLevel level, Aircraft self, List<Aircraft> planes, List<Combat.Ammo> ammo, long now, boolean lock,ServerPlayer pilot) {
        Vec3 origin = self.sensorPosition();
        ScanFrame frame = ScanFrame.aircraft(self, false);
        ScanFrame body = ScanFrame.aircraft(self, true);
        ScanFrame sight = searchMode == HELMET ? ScanFrame.of(self.sight(), body.up()) : body;
        live.clear();
        memory.values().removeIf(c -> now - c.tick >= MEMORY_TIME || c.tick > now);
        if (selected != null && !memory.containsKey(selected)) cancel(false);
        missileReturns=List.of();
        if (selectedAmmo!=null && (!selectedAmmo.active() || !ammo.contains(selectedAmmo) || selectedAmmo.friendly(pilot,self.getUUID()))) cancel(false);
        if (tracking && selectedAmmo!=null && !esa()) {
            missileReturns=scanAmmo(level,origin,frame,sight,List.of(selectedAmmo));
            if (!missileReturns.isEmpty()) return;
            cancel(false);
        }
        if (tracking && !esa()) {
            if (level.getEntity(selected) instanceof Aircraft target && eligible(self, target)) {
                Vec3 d = target.sensorPosition().subtract(origin);
                if (detected(self,target,d) && inScope(frame.angles(d,0,0,0,0))
                    && Combat.clearTerrain(level, origin, target.sensorPosition())) {
                    observe(target, now);
                    return;
                }
            }
            cancel(false);
        }
        if (!tracking && searchMode == SEARCH && designation()!=null && !cursorMoved) {
            Vec3 prediction = (selectedAmmo==null?memory.get(selected).predict(now):selectedAmmo.pos()).subtract(origin);
            var follow = frame.angles(prediction, centerX, centerY, width(), height());
            center(follow.az(), follow.el());
        }
        missileReturns=scanAmmo(level,origin,frame,sight,ammo);
        ammoTracks.clear();
        if(esa())for(var m:missileReturns)ammoTracks.add(m.id());
        if(selectedAmmo!=null && !missileReturns.contains(selectedAmmo)) cancel(false);
        List<Aircraft> contacts = new ArrayList<>();
        for (var other : planes) {
            if (other==self || !other.isAlive() || other.grounded() || !showFriends && !eligible(self,other)) continue;
            Vec3 d = other.sensorPosition().subtract(origin);
            if (!detected(self,other,d)) continue;
            var a = frame.angles(d, centerX, centerY, width(), height());
            if (esa() && !(tracking && other.getUUID().equals(selected)) && !inElevation(a.el())) {
                // A climb out of the sweep must also retire the old, level prediction.
                memory.remove(other.getUUID());
                if (other.getUUID().equals(selected)) cancel(false);
                continue;
            }
            if (!inScope(a)) continue;
            if (searchMode == SEARCH ? a.inside(centerX, centerY, width(), height())
                    || tracking && other.getUUID().equals(selected)
                    || revisit(a) && memory.containsKey(other.getUUID()) : sight.captures(d, width())) {
                contacts.add(other);
            }
        }
        contacts.sort(Comparator.comparingDouble(a -> a.getUUID().equals(selected)?-1:a.distanceToSqr(self)));
        // Passive sweeps still populate every echo. Only a designation or
        // cursor action needs the combined list sorted by slant range.
        boolean capture=searchMode==SEARCH && !pulse && cursorCapture && (cursorMoved || designation()==null);
        boolean choose=capture || searchMode!=SEARCH || now<=cycleUntil || lock && designation()==null;
        var found = choose ? new ArrayList<Candidate>() : List.<Candidate>of();
        int eligibleCount=0;
        for (Aircraft other : contacts) {
            if (eligibleCount == MAX_CONTACTS) break;
            if (!Combat.clearTerrain(level, origin, other.sensorPosition())) continue;
            if (eligible(self,other)) {
                eligibleCount++;
                if(choose && selectable(frame,origin,other.sensorPosition()))
                    found.add(new Candidate(other.getUUID(),other.sensorPosition(),null));
            }
            observe(other, now);
        }
        if(tracking) {
            if(selectedAmmo!=null || live.contains(selected))return;
            cancel(false);
        }
        if(choose) {
            for (var m:missileReturns) if (!m.friendly(pilot,self.getUUID()) && selectable(frame,origin,m.pos()))
                found.add(new Candidate(m.id(),m.pos(),m));
            found.sort(Comparator.comparingDouble(c->c.pos.distanceToSqr(origin)));
        }
        if (searchMode!=SEARCH && !live.contains(inhibit) && missileReturns.stream().noneMatch(m->m.id().equals(inhibit))) inhibit=null;
        // Moving the TWS cursor designates a real return under the bars.
        // Do not engage single-target tracking or arm the weapon here.
        if (capture) {
            Candidate nearest=null;
            double best=Double.POSITIVE_INFINITY;
            for (var candidate:found) {
                Vec3 d=candidate.pos.subtract(origin);
                var a=frame.angles(d,centerX,centerY,width(),height());
                double dx=(a.az()-cursorAz)*415/(2*limit), dy=(d.length()-cursorRange)*405/range();
                if (Math.abs(dx)>CURSOR_X || Math.abs(dy)>airframe.radarCursorHalfHeight(range())) continue;
                double gap=dx*dx+dy*dy;
                if (gap<best) { best=gap; nearest=candidate; }
            }
            designate(nearest);
        }
        if (searchMode != SEARCH || (now <= cycleUntil || lock && designation()==null) && !found.isEmpty()) {
            int current = -1;
            if (searchMode == SEARCH) {
                for (int i = 0; i < found.size(); i++) if (found.get(i).id.equals(designation())) current = i;
            }
            Vec3 direction = searchMode == SEARCH ? self.sight() : sight.forward();
            if (searchMode==SEARCH && cursorRange>=0 && current<0) {
                designate(found.stream().min(Comparator.comparingDouble(a -> {
                    Vec3 d=a.pos.subtract(origin);
                    return Math.hypot((frame.bearing(d)-cursorAz)/(2*limit),(d.length()-cursorRange)/range());
                })).orElse(null));
            } else designate(current >= 0 ? found.get((current + 1) % found.size())
                : found.stream().filter(a -> !a.id.equals(inhibit))
                    .max(Comparator.comparingDouble(a -> a.pos.subtract(origin).normalize().dot(direction))).orElse(null));
            cycleUntil = -1;
        }
        boolean designatedLive=selectedAmmo!=null || selected!=null && live.contains(selected);
        if (searchMode==SEARCH && designatedLive && !cursorMoved) {
            Vec3 d=(selectedAmmo==null?memory.get(selected).pos:selectedAmmo.pos()).subtract(origin);
            cursorAz=frame.angles(d,centerX,centerY,width(),height()).az();
            cursorRange=Math.min((int)d.length(),airframe.radarCoverage(range()));
            cursorCapture=false;
        }
        if (designatedLive
            && (searchMode == SEARCH && lock || searchMode == DOGFIGHT || searchMode == HELMET && now <= helmetUntil)) {
            tracking = true;
            helmetUntil = -1;
            if(esa())return;
            live.retainAll(selected==null?Set.of():Set.of(selected));
            memory.keySet().retainAll(live);
            missileReturns=selectedAmmo==null?List.of():List.of(selectedAmmo);
        }
    }

    private boolean selectable(ScanFrame frame,Vec3 origin,Vec3 pos) {
        return !esa() || frame.angles(pos.subtract(origin),centerX,centerY,width(),height()).inside(centerX,centerY,width(),height());
    }

    private void designate(Candidate candidate) {
        if (!Objects.equals(designation(),candidate==null?null:candidate.id)) stable=0;
        selectedAmmo=candidate==null?null:candidate.ammo;
        selected=candidate==null || candidate.ammo!=null?null:candidate.id;
    }

    private void observe(Aircraft plane, long now) {
        UUID id = plane.getUUID();
        live.add(id);
        memory.remove(id);
        memory.put(id, new Echo(plane, now));
        if (memory.size() > 128) memory.remove(memory.keySet().stream().filter(k -> !k.equals(selected)).findFirst().orElseThrow());
    }

    Source threatTo(Aircraft source,UUID id) {
        // A passive seeker never generates an RWR contact, even on a stable lock.
        if (!sees(id))return null;
        if (id.equals(selected) && (tracking || armed && !source.infrared() && stable==REQUIRED))
            return Source.LOCK;
        return Source.RFL;
    }

    private ScanFrame receiverFrame;
    void beginTick() { warnings.clear(); receiverFrame=null; }
    void clearWarning(UUID id) { warnings.remove(id); }

    void warn(Aircraft self, UUID id, Source type, Vec3 pos, boolean incoming) {
        warn(self,id,type,pos,incoming,false,null);
    }

    void warn(Aircraft self, UUID id, Source type, Vec3 pos, boolean incoming, boolean friendly, Airframe emitter) {
        Vec3 delta = pos.subtract(self.sensorPosition());
        if (delta.lengthSqr() > RWR_RANGE_SQR) return;
        float elevation=(float)Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance()));
        if(receiverFrame==null)receiverFrame=ScanFrame.aircraft(self,true);
        warnings.put(id, new Warning(id,type,receiverFrame.bearing(delta),elevation,
            (int)delta.length(),incoming,friendly,emitter));
    }

    private void report(int type, long now) {
        message = type;
        messageUntil = now + 35;
    }

    private List<MissileEcho> missileStatus(Aircraft craft,ServerPlayer pilot,List<Combat.Ammo> visible) {
        if(missileReturns.isEmpty() && visible.isEmpty()) return List.of();
        var optical=new LinkedHashSet<>(visible);
        var result=new ArrayList<MissileEcho>();
        for(var m:missileReturns) {
            if(!m.active()) continue;
            boolean friend=m.friendly(pilot,craft.getUUID());
            result.add(new MissileEcho(m.pos(),m.motion(),m.displayId(),!friend && m.equals(selectedAmmo),
                friend,optical.remove(m),false));
        }
        for(var m:optical) result.add(new MissileEcho(m.pos(),m.motion(),m.displayId(),false,false,true,true));
        return List.copyOf(result);
    }

    Status status(Aircraft craft, long now, List<Trail> trails, List<Aircraft> planes, ServerPlayer pilot,
                  List<Combat.Ammo> visibleMissiles) {
        var frame = ScanFrame.aircraft(craft, false);
        var hits = new ArrayList<Blip>();
        if (infrared != null && craft.level() instanceof ServerLevel level && level.getEntity(infrared) instanceof Aircraft target) {
            int flags = Blip.IR;
            if (live.contains(infrared) && (tracking || searchMode == SEARCH)) {
                flags |= Blip.RADAR;
                if (infrared.equals(selected)) flags |= Blip.SELECTED;
            }
            hits.add(new Echo(target, now).blip(craft, now, frame, flags));
        }
        for (var entry : memory.entrySet()) {
            UUID id = entry.getKey();
            if (id.equals(infrared) || searchMode != SEARCH && !tracking) continue;
            int bits = Blip.RADAR | (id.equals(selected) ? Blip.SELECTED : 0);
            if (showFriends && craft.level() instanceof ServerLevel world && world.getEntity(id) instanceof Aircraft a
                && a.getFirstPassenger()!=null && pilot.isAlliedTo(a.getFirstPassenger())) bits|=Blip.FRIEND;
            if (!live.contains(id)) bits |= Blip.MEMORY;
            var contact=entry.getValue().blip(craft, now, frame, bits);
            if (esa() && !(tracking && id.equals(selected)) && !inElevation(contact.elevation())) continue;
            hits.add(contact);
        }
        hits.sort(Comparator.comparingInt((Blip b) -> (b.flags() & Blip.IR) != 0 ? -1 :
            b.radarSelected() ? 0 : b.memory() ? 2 : 1).thenComparingInt(Blip::distance));
        if (hits.size()>MAX_CONTACTS) hits.subList(MAX_CONTACTS,hits.size()).clear();
        // Coalesce live optical and radar observations without upgrading stale radar memory.
        var level=pilot.serverLevel();
        var near=planes.stream().filter(a -> a!=craft && AircraftScenery.visible(a,pilot)
                && craft.distanceToSqr(a)<(double)VISUAL_RANGE*VISUAL_RANGE)
            .sorted(Comparator.comparingDouble(a -> craft.distanceToSqr(a))).toList();
        int count=0;
        for (Aircraft a:near) {
            if (count==MAX_VISUAL) break;
            var rider=a.getFirstPassenger();
            if (!Combat.clearTerrain(level,craft.sensorPosition(),a.sensorPosition())) continue;
            String name=rider instanceof ServerPlayer player &&
                level.getServer().getPlayerList().getPlayer(player.getUUID())==player ?
                player.getGameProfile().getName() : "";
            int flags=Blip.VISIBLE | (rider!=null && pilot.isAlliedTo(rider) ? Blip.FRIEND : 0);
            int index=-1;
            for(int i=0;i<hits.size();i++) {
                Blip hit=hits.get(i);
                if(hit.entity()==a.getId() && !hit.memory()) { index=i; flags|=hit.flags(); break; }
            }
            Blip visible=new Echo(a,now).blip(craft,now,frame,flags,name);
            if(index<0) hits.add(visible);
            else hits.set(index,visible);
            count++;
        }
        var threats = warnings.values().stream().sorted(Comparator.comparingInt((Warning w) -> w.incoming()?0:w.type()==Source.LOCK?1:w.type().missile()?2:3)
            .thenComparingInt(Warning::distance)).limit(MAX_WARNINGS).toList();
        var axis = frame.angles(searchMode == HELMET ? craft.sight() : frame.forward(), 0, 0, 0, 0);
        int mode = tracking ? TRACK : searchMode;
        int displayRange=mode==OFF?ranges[scale]:range();
        return new Status(craft.getId(), now, craft.position(), craft.getDeltaMovement(), mode, displayRange, tracking ? 2*limit : width(), tracking ? 2*verticalLimit : height(),
            mode == SEARCH ? centerX : mode == TRACK ? 0 : Mth.clamp(axis.az(),-limit+width()*.5f,limit-width()*.5f),
            mode == SEARCH ? centerY : mode == TRACK ? 0 : Mth.clamp(axis.el(),-verticalLimit+height()*.5f,verticalLimit-height()*.5f),
            (int)Math.max(0, helmetUntil - now), armed, armed ? 100 * (craft.infrared() ? irStable : stable) / REQUIRED : 0,
            now < messageUntil ? message : 0, armedAt, lostAt, lostAt<0?null:lastHeat, List.copyOf(hits), threats, trails, sensors()|(irCue?IR_CUE:0)|(esa()?ESA:0),cursorDistance(),cursorAz,
            missileStatus(craft,pilot,visibleMissiles));
    }

    record Echo(int id, Vec3 pos, Vec3 velocity, long tick, int frameIndex, float yaw, float pitch, float roll, long stores, int agl, int surfaces, byte gear,byte brake,int damage) {
        Echo(Aircraft plane, long now) {
            this(plane.getId(), plane.sensorPosition(), plane.getDeltaMovement(), now, plane.airframe().ordinal(),
                plane.getYRot(), plane.getXRot(), plane.bank(), plane.displayStores(), plane.clearance(), plane.surfaces(), plane.gearStep(),plane.brakeStep(),plane.damageMask());
        }
        Vec3 predict(long now) { return pos.add(velocity.scale(now - tick)); }
        Blip blip(Aircraft self, long now, ScanFrame frame, int flags) {
            return blip(self,now,frame,flags,"");
        }
        Blip blip(Aircraft self, long now, ScanFrame frame, int flags, String name) {
            Vec3 point = predict(now);
            Vec3 d = point.subtract(self.sensorPosition());
            Radar radar = self.radar;
            var a = frame.angles(d, radar.centerX, radar.centerY, radar.width(), radar.height());
            return new Blip(id, point, velocity, a.az(), a.el(), (int)d.length(), flags, frameIndex, yaw, pitch, roll, stores, agl, surfaces, gear, brake,
                (float)(self.getDeltaMovement().subtract(velocity).dot(d.normalize())*20),damage,name);
        }
    }
}
