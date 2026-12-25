package n7.bondcast.faces

import kotlin.math.atan2
import kotlin.math.min

/**
 * Поверхность золота: сетка лица, закрытые глаза и рот и юбка за край — на волосы и под челюсть.
 *
 * Плитка — развёртка среднего лица на цилиндр, для всех одна: поэтому карту потока ([MidasFlow]) считаем заранее, а не с первым лицом в кадре.
 */
internal object MidasMesh {

    /** Сторона плитки, в высотах лица. */
    const val TILE = 1.6

    // прорезь для глаза в плитке, в высотах лица: место от середины (вторая — зеркально) и половины ширины и высоты
    const val EYE_X = .222
    const val EYE_Y = -.158
    const val EYE_WIDTH = .104
    const val EYE_HEIGHT = .066

    /** Края отверстий; в середине каждого — своя точка, номера подряд с [FaceMesh.POINTS]. */
    val HOLES = arrayOf(
        intArrayOf(33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246),
        intArrayOf(263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466),
        FaceMesh.INNER,
    )

    /** Ширина двух рядов юбки, в высотах лица. */
    val SKIRT = doubleArrayOf(.10, .27)

    /** Первая точка юбки: ряд за рядом, в порядке [FaceMesh.OVAL]. */
    val SKIRT_FROM = FaceMesh.POINTS + HOLES.size
    val POINTS = SKIRT_FROM + SKIRT.size * FaceMesh.OVAL.size

    val triangles: ShortArray by lazy {
        val out = ArrayList<Int>()
        for (i in FaceMesh.triangles) out += i.toInt()
        HOLES.forEachIndexed { k, ring ->
            for (i in ring.indices) out += listOf(ring[i], ring[(i + 1) % ring.size], FaceMesh.POINTS + k)
        }
        val oval = FaceMesh.OVAL
        for (i in oval.indices) {
            val j = (i + 1) % oval.size
            val a = SKIRT_FROM + i
            val b = SKIRT_FROM + j
            out += listOf(oval[i], oval[j], a, oval[j], b, a, a, b, a + oval.size, b, b + oval.size, a + oval.size)
        }
        ShortArray(out.size) { out[it].toShort() }
    }

    /** Место точек в плитке, 0..1, y вниз. */
    val places: Floats by lazy { unwrap() }

    /** 1 — точка едет с застывшей маской, 0 — остаётся на живом краю лица. */
    val hold: DoubleArray by lazy {
        val ring = IntArray(FaceMesh.POINTS) { HOLD.size }
        for (i in FaceMesh.OVAL) ring[i] = 0
        val lines = FaceMesh.triangles
        repeat(HOLD.size) {
            for (i in lines.indices) {
                val next = if (i % 3 == 2) lines[i - 2] else lines[i + 1]
                val a = lines[i].toInt()
                val b = next.toInt()
                ring[a] = min(ring[a], ring[b] + 1)
                ring[b] = min(ring[b], ring[a] + 1)
            }
        }
        DoubleArray(FaceMesh.POINTS) { HOLD.getOrElse(ring[it]) { 1.0 } }
    }

    /** Сколько держит маска, считая рядами от края лица. */
    private val HOLD = listOf(0.0, .45, .85)

    private fun unwrap(): Floats {
        val at = Floats(POINTS * 2)
        val top = FaceMesh.FOREHEAD * 3
        val chin = FaceMesh.CHIN_TIP * 3
        val y = (shape(top + 1) + shape(chin + 1)) / 2
        val z = (shape(top + 2) + shape(chin + 2)) / 2
        for (i in 0 until FaceMesh.POINTS) {
            at[i * 2] = atan2(shape(i * 3), z - shape(i * 3 + 2) + .46) * .47 / TILE + .5
            at[i * 2 + 1] = (shape(i * 3 + 1) - y) / TILE + .5
        }
        HOLES.forEachIndexed { k, ring ->
            for (axis in 0..1) at[(FaceMesh.POINTS + k) * 2 + axis] = ring.sumOf { at[it * 2 + axis] } / ring.size
        }
        FaceMesh.OVAL.forEachIndexed { k, i ->
            val u = at[i * 2] - .5
            val v = at[i * 2 + 1] - .5
            for (row in SKIRT.indices) {
                val o = (SKIRT_FROM + row * FaceMesh.OVAL.size + k) * 2
                val grown = 1 + SKIRT[row] / TILE / length(u, v)
                at[o] = u * grown + .5
                at[o + 1] = v * grown + .5
            }
        }
        return at
    }

    /** Число среднего лица: x, y вниз и глубина от зрителя, в высотах лица. */
    private fun shape(i: Int): Double {
        var n = 0
        for (k in 0..2) n = n * 64 + SHAPE[i * 3 + k].code - 48
        return (n - 131072) / 10000.0
    }

    /** Из lab/faces/shader/face.json: на число три знака по шесть бит, считая от нуля в ASCII; десятитысячные доли плюс 2^17. */
    private const val SHAPE = """P00OcIOebP00OQ1OZ>P00OX0OgkOk<O>6Oc8P00OK;OXKP00OCWO[BP00O0JOm8O@^NoQPB6P00NYhP22P00NP2P1SP00N7oP9iP00OeLOf:P00OgMOgmP00OhfOjEP00P4jOmLP00""" +
        """P7AOlTP00P:KOk_P00P=COm2P00P@nP2YOn`OTLO]8OjhOU3OdWNoUNR]P`JOTVO6GP;MON2O71P<9OG_O6<P=oO?1O0oPBcOYkO4EP<SOK8N[iP9lOSJN]9P9eOC\N]_P<2O>eNaT""" +
        """P>FO<6O49PEQO[7PEhP7>O>ZNl<PD7NmCNmhP_NO5kNn5PKhOS4OM<P4>Oi\ObnOfbOjZOgnOh^OcWOfFOimO_kOioOmXOfMOj0OjeOcNOl>OnAOW`P5;P5ZOk]OQ5OZXOjcOKMOY>""" +
        """O9ONZoPB;O^dO>>P4mOaKOPlOh]O`nONEOjJO@DOL3P;MOk1OD>O]6OGGNQdP8hO?<NU7P=^O5WNH2PV1ObFNV\P3POZ9Na\P;GOT8OneP6mO5UOf^PhSOeXOShOjNOi8OUXOj2O]B""" +
        """P1MP5fO_\P1<P48O<\NPoP@SOa^OSjOkZORSNQYP5=OQ`NKmP4NOMEN:RP@NO99NM2PITOOoND5P:5O6VNWmPGHO33NUcPRlOj2OeVOg3Oe0OhCOioOaVOk8OmIOfdOU3Ol0O^?P1G""" +
        """P4oO_]P3ZP23O`XP12P4NOfROQOOc6OdnOlUOo0Og]OjUOl_OkCOi<OjjOhOP@LP2POiLP<SOm<Oi^P9`OlAOjFP6cOm=Ok;P4`OmoOdgP3EP11OcIP4CP09Oa`P5kOo8O`DP7JOoo""" +
        """OZ6OcHOokNmSOGLQ3eOo3OV>OdIOc:P2?P3<OaHP34P2;OiiOX1OiJOc>OWJOoJOiQOVoOi`OXAOAmP6KOMfOEOP83O`<OPoOmJO>gN?cPJOOB6NFmPA@OERNLaP9mO[WP9NP3WO`f""" +
        """NMNP1fO_:NDWP66O]EN8GP:dOB9O4GP@TO6hO83PH?O]BO2:P=LO:ENePPChObgO:0P3HOcAONEOcDO1YO;>PN5O:MO=2PBIOB4O?_P<bOM[O??P:^OVTO=8P9OO]9O:;P8LOjSO1[""" +
        """Oo1O3BOHUPK7O73NckPFoOlZOT<O]\O`YODSP1_Nk9Nl;Q2eOb2O6LP87O_LOQGP2YO<GNkiPEAOcAOJjOeUO0\OV8PoaO]TNo^P?5Of\OF_O`EOBZP7fPIgOBPP=VPS_Nn\OGnP_M""" +
        """O;NOo<PQ6NoWN`nP[2OYaPJhP:6OmBOV1OdVO[>OI>P3KO1_NnRPQROGSO3KP>ROMPO45P=7O^@P4RP2gO5NOTFPKGOd5PRdP;OORUPJDPF1OK9PEAPKlP00NEIP52P00PT?P9iOSF""" +
        """O3LP<mOXGO25P=cO[_O0gP?7O3LNbFPM5OX2Nh?P<YORSNdKP;oOLENcAP<?OF2NdQP=ZOB3Ng?P?JNlDN^=Pk?OCLO1`P@PP00O\OOhcO_OO__OmiOeCORZOhaOiDO\hOiEP00Nf[""" +
        """P1\OJFP?JPD`OQYPE2P?YOcoPOTP58O;\P4>P^MO[dNlkP>:Og6O;XOkZP00PPjP3eOZWPNnP?dO1COUOP]8OgPP4>OoKOfCP5YOnSOdnP81OmOOd0P:NOn<Oa5P=bP2AOaQOnTP1a""" +
        """O_FOn?P1UO]aOmZP1^OVJOhRP3DO=LOXMP?oOf_O5CP1WObZNgkP;3O^fNiKP=DObXOn\P1eO=oOg4PG4Oh_NgGP4_O]\PAQP5<P00O=?OaAOjgO8IOhZP00O7BOgMOd9OEROjaP00""" +
        """PKgP1cP00PF1P2YOfYPE8P3GOQRP6;P9>OYVOU_P3fOV`P<RP79OJ0OShP5hOSRO[JP3mOF@O]TP98OdfPJZP38OabOIWOnLOLAP9]P>JOSCP@4P;AOMIOnSP9gO7mO^ePLHOEKOn\""" +
        """P?CO55ObaPYKOOaOcIP60OclO?lOnkOe2OPVOb6Oc8ORSOgmOf`OLFO^CO]WN^WP9>OS2NXmP8eOIQNXJP9[OAjNZaP<:O<]N_1P?WO9jNllPGaNm?O:oP_WO>nO7KPB5OE[O9eP>]""" +
        """OMfO:RP<DOUbO9GP:`O[`O6fP;BO`0O4NP:lNkkO9UQ5DOc\OTJOj^OgCO@oOf[OhBOPKO]ROk0OSTO_VOhQOQVO`?OdnOVMOlSOk:OT:O^5OklOUDOdWO_iNoKP><OcFO0AP:aOe_""" +
        """O12P7BO@3Ni\PASO<BNfFPA\P4dO>6Oc8P_BNoQPB6P44OUDOdWQ0KNR]P`JPKJO6GP;MPQnO71P<9PXAO6<P=oP`oO0oPBcPF5O4EP<SPThN[iP9lPLVN]9P9eP\DN]_P<2Pa;NaT""" +
        """P>FPcjO49PEQPDiPEhP7>PaFNl<PD7Q2]NmhP_NPj5Nn5PKhPLlOM<P4>P6DObnOfbP5FOgnOh^P<IOfFOimP@5OioOmXP9SOj0OjeP<ROl>OnAPH@P5;P5ZP4COQ5OZXP5=OKMOY>""" +
        """PfQNZoPB;PA<O>>P4mP>UOPlOh]P?2ONEOjJP_\OL3P;MP4oOD>O]6PXYNQdP8hP`dNU7P=^PjINH2PV1P=ZNV\P3PPEgNa\P;GPKhOneP6mPjKOf^PhSP:HOShOjNP6hOUXOj2PB^""" +
        """P1MP5fPA=P1DP3dPcDNPoP@SP>BOSjOkZPMMNQYP5=PN@NKmP4NPR[N:RP@NPfgNM2PITPP1ND5P:5PiJNWmPGHPlmNUcPRlP5nOeVOg3P;0OhCOioP>JOk8OmIP9<OU3Ol0PAaP1G""" +
        """P4oP@CP3ZP23P@DP1<P48P9NOQOOc6P;2OlUOo0P8COjUOl_P4]Oi<OjjP7QP@LP2PP6TP<SOm<P6BP9`OlAP5ZP6cOm=P4eP4`OmoP;9P3EP11P<WP4CP09P>@P5kOo8P?\P7JOoo""" +
        """PEjOcHOokQ2MOGLQ3eP=RP2MP2PP>XP34P2;P67OX1OiJP<bOWJOoJP6OOVoOi`PG_OAmP6KPR:OEOP83P?dOPoOmJPa9N?cPJOP]jNFmPA@PZNNLaP9mPDIP9NP3WP?:NMNP1fP@f""" +
        """NDWP66PB[N8GP:dP]gO4GP@TPi8O83PH?PB^O2:P=LPe[NePPChP=9O:0P3HP<_ONEOcDPnGO;>PN5PeSO=2PBIP]lO?_P<bPREO??P:^PILO=8P9OPBgO:;P8LP5MO1[Oo1Pl^OHU""" +
        """PK7PhmNckPFoP1@OTLO]8P?GODSP1_Q4gNl;Q2eP=nO6LP87P@TOQGP2YPcYNkiPEAP<_OJjOeUPoDOV8PoaPBLNo^P?5P9DOF_O`EP]FP7fPIgP]PP=VPS_Q1DOGnP_MPdROo<PQ6""" +
        """Q0IN`nP[2PF?PJhP:6P0mOV>OdIPDbOI>P3KPnANnRPQRPXMO3KP>RPRPO45P=7PA`P4RP2gPjROTFPKGP;kPRdP;OPMKPJDPF1PTgPEAPKlPLZO3LP<mPGYO25P=cPDAO0gP?7PlT""" +
        """NbFPM5PGnNh?P<YPMMNdKP;oPS[NcAP<?PYnNdQP=ZP]mNg?P?JQ3\N^=Pk?P\TO1`P@PP@QO__OmiP:]ORZOhaP6\O\hOiEPUZP?JPD`PNGPE2P?YP<1POTP58PdDP4>P^MPD<Nlk""" +
        """P>:P8jO;XOkZPEIPNnP?dPn]OUOP]8P8PP4>OoKP9]P5YOnSP;2P81OmOP<0P:NOn<P>kP=bP2AP?>OndP1AP@ZOn?P1UPB?OmZP1^PIVOhRP3DPbTOXMP?oP9AO5CP1WP=FNgkP;3""" +
        """PA:NiKP=DP=HOn\P1ePb1Og4PG4P7ANgGP4_PBDPAQP5<P59O8IOhZP;gOEROjaP9GPE8P3GPNNP6;P9>PFJOU_P3fPI@P<RP79PV0OShP5hPLNO[JP3mPY`O]TP98P;:PJZP38P>>""" +
        """OIWOnLPS_P9]P>JPL]P@4P;APRWOnSP9gPh3O^ePLHPZUOn\P?CPjkObaPYKPP?OcIP60P<4O?lOnkP:nOPVOb6P<hORSOgmP9@OLFO^CPBIN^WP9>PLnNXmP8ePVONXJP9[P^6NZa""" +
        """P<:PcCN_1P?WPf6NllPGaQ2aO:oP_WPa2O7KPB5PZEO9eP>]PR:O:RP<DPJ>O9GP:`PD@O6fP;BP@0O4NP:lQ45O9UQ5DP<DOTJOj^P8]O@oOf[P7^OPKO]RP50OSTO_VP7OOQVO`?""" +
        """P;2OVMOlSP3FOT<O]\P2^OV1OdVP@7NoKP><P<ZO0AP:aP:AO12P7BP_mNi\PASPc^NfFPA\"""
}
