package net.block_thunder.client.hud;

import net.block_thunder.network.FlightNetwork.Source;
import net.block_thunder.network.FlightNetwork.Warning;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** Sample only live search reports. Lock, launch, missile and loss bypass the sample hold. */
public final class ReceiverContacts {
    // 00.58.22.41: ADS steps about once a second, NVL stays circled for three.
    private static final int SEARCH_TICKS=20, NEW_TICKS=60, GAP_TICKS=20;
    public enum Pulse { NONE, SCAN, SPECIAL }

    private static final class Contact {
        final long first;
        long last, next;
        int received, refreshed;
        Warning sample;

        Contact(long tick) { first=last=next=tick; }

        boolean receive(Warning w,long tick,int now) {
            boolean due=tick>=next;
            // A late report moves the next sample with it. Never replay missed scans in a burst.
            if (due) next=tick+SEARCH_TICKS;
            if (due || !search(w) || sample==null || sample.type()!=w.type()
                    || sample.emitter()!=w.emitter() || sample.friendly()!=w.friendly() || sample.incoming()!=w.incoming()) {
                sample=w;
                refreshed=now;
            }
            received=now;
            last=tick;
            return due && search(w) && !w.friendly();
        }

        boolean fresh(int now) { return last-first+Math.max(0,now-received)<NEW_TICKS; }
    }

    private final HashMap<UUID,Contact> contacts=new HashMap<>();

    private static boolean search(Warning w) {
        return !w.incoming() && (w.type()==Source.ADS || w.type()==Source.AAA || w.type()==Source.RFL);
    }

    public Pulse update(List<Warning> signals,long tick,int now) {
        contacts.values().removeIf(c -> tick<c.last || tick-c.last>GAP_TICKS);
        Pulse pulse=Pulse.NONE;
        boolean urgent=false;
        for(Warning w:signals) {
            Contact c=contacts.computeIfAbsent(w.id(),id -> new Contact(tick));
            if (c.receive(w,tick,now)) {
                if (c.fresh(now)) pulse=Pulse.SPECIAL;
                else if (pulse==Pulse.NONE) pulse=Pulse.SCAN;
            }
            if (w.launchAlarm() || w.type()==Source.LOCK) urgent=true;
        }
        return urgent?Pulse.NONE:pulse;
    }

    public boolean fresh(UUID id,int now) {
        Contact c=contacts.get(id);
        return c==null || c.fresh(now);
    }

    Warning display(Warning w) {
        if (!search(w)) return w;
        Contact c=contacts.get(w.id());
        Warning sample=c==null?null:c.sample;
        // Rendering can observe a mode change one frame ahead of the next client tick.
        return sample!=null && search(sample) && sample.type()==w.type() && sample.emitter()==w.emitter() && sample.friendly()==w.friendly()
            ?sample:w;
    }

    int tint(Warning w,int ink,int now,float partial) {
        if (!search(w)) return ink;
        Contact c=contacts.get(w.id());
        if (c==null || w!=c.sample) return ink;
        // Identified search returns fade between sweeps. Keep the legacy ADS decay.
        float age=Math.clamp((now-c.refreshed+partial)/SEARCH_TICKS,0f,1f);
        float fade=w.emitter()==null ? .08f*age : .78f*Math.max(0,age-.25f)/.75f;
        return (ink&0x00ffffff) | (Math.round((ink>>>24)*(1-fade))<<24);
    }

    public void clear() { contacts.clear(); }
}
