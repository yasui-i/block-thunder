package net.block_thunder.aircraft;

import net.block_thunder.network.FlightNetwork;

import static net.block_thunder.aircraft.Pylon.*;

public enum Airframe {
    F16C("f16c", "F-16C",
        new String[]{"aim120-1", "aim120-2", "missile1", "missile2"},
        new String[]{"bomb1", "bomb2", "agm65-1", "agm65-2", "diaocang", "bone5", "bone29"}, 20.6, 1.10,
        skip(0), skip(0), skip(0), skip(0), p(1,3,5), p(2,1,5), skip(0), p(3,0,5), p(4,2,5),
        skip(0), skip(0), skip(0), skip(0)),
    J10C("j10c", "J-10C",
        new String[]{"pl-12-1", "pl-12-3", "pl-12-2", "pl-12-4", "pl-12-5", "pl-12-6", "missile1", "missile2", "inboardR", "inboardL"},
        new String[]{"bone5", "bone29"}, 2039.0/72, 3.76,
        skip(0), p(1,7,PL_IR), pair(2,1,3,PL_IR|PL12A,PL12A), p(3,9,PL_IR|PL12A).orFuel(9),
        skip(4), skip(5), pair(6,5,4,0,PL12A).orFuel(10), skip(7), skip(8), p(9,8,PL_IR|PL12A).orFuel(8),
        pair(10,0,2,PL_IR|PL12A,PL12A), p(11,6,PL_IR), skip(0)),
    J16("j16", "J-16",
        new String[]{"centerFront", "centerRear", "innerL", "innerR", "midL", "midR",
            "intakeL", "intakeR", "missileOuterL", "missileOuterR", "missileTipL", "missileTipR"},
        new String[]{"AG"}, 2513.0/72, 4.0,
        p(1,10,PL_IR), p(2,8,PL_IR|PL12A), p(3,4,PL_IR|PL12A), p(4,2,PL12A), p(5,6,PL12A),
        p(6,0,PL12A), skip(7), p(8,1,PL12A), p(9,7,PL12A), p(10,3,PL12A),
        p(11,5,PL_IR|PL12A), p(12,9,PL_IR|PL12A), p(13,11,PL_IR)),
    J15T("j15t", "J-15T",
        new String[]{"pl-12-2","pl-12-1","intakeL","intakeR","innerL","innerR","twinInL","twinInR","twinOutL","twinOutR",
            "2","4","1","3"},
        new String[]{"bone5","bone","flameL","flameR"}, 2384.0/72, 4.0,
        p(1,12,PL_IR), p(2,10,PL_IR), pair(3,8,6,PL_IR|PL12A,PL12A), p(4,4,PL12A), p(5,2,PL12A),
        p(6,0,PL12A), skip(7), p(8,1,PL12A), p(9,3,PL12A), p(10,5,PL12A),
        pair(11,9,7,PL_IR|PL12A,PL12A), p(12,11,PL_IR), p(13,13,PL_IR)),
    SU30SM2("su30sm2", "Su-30SM2", new String[]{"frontL","rearL","innerL","innerR","midL","midR",
            "intakeL","intakeR","outerL","outerR","tipL","tipR","frontR","rearR"}, J16.hidden.clone(), 2304.0/72, 4.0,
        p(1,10,R74), p(2,8,R74|R77), p(3,4,R74|R77), p(4,2,R77), p(5,6,R77),
        pair(6,0,12,R77,R77), skip(7), pair(8,1,13,R77,R77), p(9,7,R77), p(10,3,R77),
        p(11,5,R74|R77), p(12,9,R74|R77), p(13,11,R74)),
    F15EX("f15ex", "F-15EX", new String[]{"cftFrontL","cftFrontR","cftRearL","cftRearR",
            "shoulderOutL","shoulderOutR","shoulderInL","shoulderInR","lowerOutL","lowerOutR",
            "lowerInL","lowerInR","outerL","outerR","outerInL","outerInR"},
        new String[]{"Obb","diaocang"},2647.0/72,4.0,
        skip(0), pair(1,12,14,0,EAGLE), p(2,4,EAGLE), pair(3,8,10,0,C5|AM_D).orFuel(16), p(4,6,EAGLE),
        pair(5,0,2,0,AM), fuel(8,17), pair(11,1,3,0,AM), p(12,7,EAGLE),
        pair(13,9,11,0,C5|AM_D).orFuel(18), p(14,5,EAGLE), pair(15,13,15,0,EAGLE), skip(0)),
    RAFALE("rafale","Rafale C F3-R",new String[]{"bellyL","bellyR","midL","midR","outerL","outerR","tipL","tipR"},
        new String[]{},1855.0/72,3.65,
        p(1,6,MICA|MAGIC), p(2,4,MICA), p(3,2,MICA), fuel(4,16), p(5,0,MICA), skip(6),
        fuel(7,17), skip(8), p(9,1,MICA), fuel(10,18), p(11,3,MICA), p(12,5,MICA), p(13,7,MICA|MAGIC)),
    TYPHOON("typhoon","EF-2000 (AESA)",new String[]{"foreL","foreR","aftL","aftR","innerL","innerR","outerL","outerR","tipL","tipR"},
        new String[]{},2097.0/72,3.8,
        p(1,8,IRIS|NINE_M), pair(2,4,6,EF,EF), fuel(3,16), skip(4), p(5,0,AM_B|C5),
        p(6,2,AM_B|C5), fuel(7,17), p(8,3,AM_B|C5), p(9,1,AM_B|C5), skip(10),
        fuel(11,18), pair(12,5,7,EF,EF), p(13,9,IRIS|NINE_M));

    // Keep the registry and wire order stable for legacy worlds. Only list selectable aircraft here.
    public static final java.util.List<Airframe> AVAILABLE =
        java.util.List.of(J10C, J16, J15T, SU30SM2, F15EX, RAFALE, TYPHOON);

    public boolean euroDelta() { return this==RAFALE || this==TYPHOON; }
    public boolean separateTanks() { return this==F15EX || euroDelta(); }

    public final String id;
    public final String name;
    public final double maxSpeed;
    public final double takeoffSpeed;
    public final String[] stores;
    public final String[] hidden;

    // Tank IDs never enter the ammunition pool.
    public static final int CENTRE_TANK=10;
    public static final int LEFT_TANK=9, RIGHT_TANK=8;
    // Eagle tanks have separate UI slots. The two wing tanks replace the lower twins.
    public int tankIndex(int position) {
        return separateTanks() ? 16+position : position==0?LEFT_TANK:position==1?CENTRE_TANK:RIGHT_TANK;
    }
    public int tankSlots() { return tankSlots; }
    public int availableTanks(int allowed,int missiles) {
        int result=0;
        for(Pylon p:pylons)if(p.tank()>=0) {
            if((p.rails()&(~allowed|missiles))!=0)continue;
            // Independent delta wing tanks still require an intact wing.
            if(euroDelta() && p.tank()!=17 && (allowed&(p.tank()==16?0x10:0x20))==0)continue;
            result|=1<<p.tank();
        }
        return result;
    }
    public int stations() { return (1<<stores.length)-1; }
    public int countermeasureCapacity() { return this==RAFALE ? 52 : this==TYPHOON ? 32 : this==F15EX ? 180 : this==SU30SM2 ? 98 : this==J10C ? 72 : this==J15T ? 48 : 96; }
    public int defaultFlares() { return this==RAFALE ? 16 : this==TYPHOON ? 32 : this==F15EX ? 60 : this==SU30SM2 ? 18 : this==J10C ? 72 : 20; }
    public int cannonCapacity() { return this==RAFALE ? 125 : this==F15EX ? 512 : this==J10C ? 200 : twinEngine() ? 150 : 0; }
    public String gun() { return this==RAFALE ? "30 mm 30M791" : this==TYPHOON ? "27 mm BK 27" : this==F15EX ? "20 mm M61A1" : this==SU30SM2 ? "30 mm GSh-30-1" : this==J10C ? "23 mm Type 23-3" : "30 mm Type 30-4"; }
    public boolean singleRingReceiver() { return euroDelta() || this==SU30SM2 || this==F15EX; }
    public boolean tandem() { return this==J16 || this==SU30SM2; }
    public boolean twinEngine() { return euroDelta() || tandem() || this==J15T || this==F15EX; }
    // Two independent 16-bit planes encode an alternate model and the
    // Eagle's third radar model. Only mounted rails may carry a selection.
    public static int variantMask(int rails) { return rails | rails<<16; }
    public static int variantAt(int variants,int rail) {
        return (variants>>>rail&1) | (variants>>>(16+rail)&1)<<1;
    }
    public int typeShift() { return this==F15EX ? 12 : this==TYPHOON ? 16 : this==RAFALE ? 20 : Aircraft.TYPE_SHIFT; }
    public int infraredRails() { return infraredRails; }
    public boolean validWeapons(int racks,int heat,int variants) {
        if((racks&~stations())!=0 || (heat&~racks)!=0 || (variants&~variantMask(racks))!=0)return false;
        for(Pylon p:pylons) {
            int used=racks&p.rails();
            if(used==0)continue;
            boolean two=Integer.bitCount(used)==2;
            int alt=variantAt(variants,p.first());
            boolean ir=(heat&used)!=0;
            if((used&1<<p.first())==0 || ir && (heat&used)!=used
                || two && alt!=variantAt(variants,p.second()) || !supports(ir,alt)
                || !p.accepts(missileModel(ir,alt),two))return false;
        }
        return true;
    }
    public boolean supports(boolean heat,int variant) {
        return switch(variant) {
            case 0 -> true;
            case 1 -> this==TYPHOON || this==F15EX || heat && (this==J10C || this==J16 || this==J15T || this==RAFALE || this==SU30SM2);
            case 2 -> this==F15EX && !heat;
            default -> false;
        };
    }
    public boolean usesSpool() {return this!=F16C;}
    public boolean metricRadar() { return this!=F16C && this!=F15EX; }
    public int defaultInfrared() { return switch(this) { case RAFALE -> 0xc0; case TYPHOON -> 0x300; case J16 -> 0xf00; case SU30SM2 -> 0xc00; case F15EX -> 0xf000; case J15T -> 0x3c00; case J10C -> 0xc0; case F16C -> 12; }; }
    public boolean electronicScan() { return this!=F16C; }
    public int radarLimit() { return this==TYPHOON ? 100 : this==SU30SM2 || this==F16C ? 120 : 70; }
    public int elevationLimit() { return this==SU30SM2 ? 60 : radarLimit(); }
    public int radarCoverage(int range) { return this==RAFALE ? range : this==TYPHOON ? Math.min(range,150000) : radarLimit()==70 ? Math.min(range,140000) : range; }
    // A newly opened radar starts with its range cursor at the screen centre.
    // Keep the last manually slewed value when the pilot changes scale.
    public int radarCursorStart(int range) { return Math.min(range/2,radarCoverage(range)); }
    public double radarCursorHalfHeight(double range) {
        return metricRadar() ? Math.max(10,405000/range) : FlightNetwork.CURSOR_Y;
    }

    // Both the editor and the in-flight preview use this same grid. Padding
    // (station 0) has no rails and does not renumber the physical stations.
    public static final int LOADOUT_COLUMNS=13;
    private final Pylon[] pylons;
    private final int infraredRails,tankSlots;
    Airframe(String id, String name, String[] stores,
             String[] hidden, double maxSpeed, double takeoffSpeed, Pylon... pylons) {
        this.id = id;
        this.name = name;
        this.stores = stores;
        this.hidden = hidden;
        this.maxSpeed = maxSpeed;
        this.takeoffSpeed = takeoffSpeed;
        if(pylons.length!=LOADOUT_COLUMNS)throw new IllegalArgumentException("Invalid loadout grid "+id);
        this.pylons=pylons;
        int rails=0,ir=0,tanks=0;
        for(var p:pylons) {
            if((rails&p.rails())!=0)throw new IllegalArgumentException("Duplicate rail "+id);
            rails|=p.rails();
            if(p.tank()>=0)tanks|=1<<p.tank();
            int heat=PL_IR|R74|NINE_X|NINE_M|IR|IRIS|MAGIC|4;
            if(((p.single()|p.twin())&heat)!=0)ir|=1<<p.first();
            if((p.twin()&heat)!=0)ir|=1<<p.second();
        }
        if(rails!=stations())throw new IllegalArgumentException("Missing rail "+id);
        infraredRails=ir;
        tankSlots=tanks;
    }

    public String storeName(int index) {
        if (index < 0 || index >= stores.length) return "—";
        return weapon(shortRange(index));
    }

    public String weapon(boolean heat) { return weapon(heat,0); }
    public String weapon(boolean heat,int variant) {
        if(variant!=0 && this==F15EX)return heat?"AIM-9M":variant==2?"AIM-120C-5":"AIM-120B";
        if(variant!=0 && this==TYPHOON)return heat?"AIM-9M":"AIM-120B";
        if(variant!=0 && this==RAFALE)return "R.550 Magic 2";
        if(variant!=0 && this==SU30SM2)return "R-74M";
        if(variant!=0)return this==J10C?"PL-8B":"PL-10";
        if (this==RAFALE) return heat ? "MICA-IR" : "MICA-EM";
        if (this==TYPHOON) return heat ? "IRIS-T" : "AIM-120C-5";
        if (this==SU30SM2) return heat ? "R-74M2" : "R-77-1";
        if (this==F15EX) return heat ? "AIM-9X" : "AIM-120D";
        if (this==F16C) return heat ? "AIM-9" : "AIM-120";
        return !heat ? "PL-12A" : this==J10C ? "PL-10" : "PL-8B";
    }

    public int missileModel(boolean heat,int variant) {
        boolean alternate=variant!=0;
        return switch(this) {
            case RAFALE -> alternate?16:heat?11:10;
            case TYPHOON -> (alternate?14:12)+(heat?1:0);
            case SU30SM2 -> alternate?17:heat?7:6;
            case F15EX -> alternate?(heat?15:variant==2?12:14):heat?9:8;
            case F16C -> heat?2:0;
            case J10C,J15T,J16 -> !heat?4:(this==J10C)^alternate?3:5;
        };
    }

    public boolean shortRange(int index) {
        return (defaultInfrared() & (1<<index))!=0;
    }

    public int columns() { return pylons.length; }
    public Pylon pylon(int column) { return pylons[column]; }
    public int slotAt(int column) { return pylons[column].first(); }
    public int secondSlotAt(int column) { return pylons[column].second(); }
    public boolean leftIndicator(int slot) {
        if(slot<0 || slot>=stores.length)return false;
        if(this==J10C)return (slot&1)!=0;
        for(int i=0;i<columns()/2;i++)if((pylons[i].rails()&1<<slot)!=0)return true;
        return false;
    }
}
