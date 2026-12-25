package net.block_thunder.aircraft;

/** One column of Gaijin's suspended-armament table. Numbers are one-based.
 * A rail ID is stable across worlds, irrespective of screen order. A double
 * is one preset with two expendable rounds. A dash is a non-air-combat slot. */
public record Pylon(int number,int first,int second,int single,int twin,int tank) {
    static final int PL10=1<<3, PL12A=1<<4, PL8B=1<<5, R77=1<<6, R74=(1<<7)|(1<<17),
        AM_D=1<<8, NINE_X=1<<9, EM=1<<10, IR=1<<11, C5=1<<12,
        IRIS=1<<13, AM_B=1<<14, NINE_M=1<<15, MAGIC=1<<16;
    static final int PL_IR=PL8B|PL10, MICA=EM|IR, AM=AM_B|C5|AM_D,
        EAGLE=AM|NINE_M|NINE_X, EF=AM_B|C5|NINE_M|IRIS;

    static Pylon p(int number,int rail,int models) { return new Pylon(number,rail,-1,models,0,-1); }
    static Pylon skip(int number) { return p(number,-1,0); }
    static Pylon fuel(int number,int tank) { return new Pylon(number,tank,-1,0,0,tank); }
    static Pylon pair(int number,int first,int second,int single,int twin) {
        return new Pylon(number,first,second,single,twin,-1);
    }
    Pylon orFuel(int slot) { return new Pylon(number,first,second,single,twin,slot); }
    public int rails() {
        return (single|twin)==0 ? 0 : 1<<first | (second<0?0:1<<second);
    }
    public boolean accepts(int model,boolean two) {
        return ((two?twin:single)&1<<model)!=0;
    }
}
