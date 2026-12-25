package n7.bondcast.faces

/** Сетки жвачки. Треугольники — по три номера вершин. */
internal object GumMesh {

    /** Лицо анфас: где на нём каждая точка, x и y в высотах лица от середины рта. По нему прилипшая жвачка ложится на любое лицо одинаково. */
    val canon: Floats by lazy {
        val packed = CANON.filter { it != '\n' }
        Floats(FaceMesh.POINTS * 2).also {
            for (i in 0 until it.size) it[i] = ((packed[i * 2].code - 48) * 64 + packed[i * 2 + 1].code - 48) * .0003 - .78
        }
    }

    /** Вершины по строкам, в каждой на одну больше, чем клеток. */
    fun grid(columns: Int, rows: Int): ShortArray {
        val out = ShortArray(columns * rows * 6)
        var o = 0
        for (j in 0 until rows) for (i in 0 until columns) o = cell(out, o, j * (columns + 1) + i, columns + 1)
        return out
    }

    /** Отдельные ленты: в каждой пары вершин от края до края. */
    fun ribbons(count: Int, steps: Int): ShortArray {
        val out = ShortArray(count * steps * 6)
        var o = 0
        for (n in 0 until count) for (i in 0 until steps) o = cell(out, o, (n * (steps + 1) + i) * 2, 2)
        return out
    }

    /** @param below через сколько номеров вершина под этой. */
    private fun cell(out: ShortArray, at: Int, a: Int, below: Int): Int {
        out[at] = a.toShort()
        out[at + 1] = (a + 1).toShort()
        out[at + 2] = (a + below).toShort()
        out[at + 3] = (a + 1).toShort()
        out[at + 4] = (a + below + 1).toShort()
        out[at + 5] = (a + below).toShort()
        return at + 6
    }

    /** Из lab/faces/shader/face.json: на число два знака по шесть бит, считая от нуля в ASCII. */
    private const val CANON = """XXTKXXNCXXPXW1GoXXLFXXIeXXCKHgC8XX;kXX8YXX0XXXU7XXUbXXV?XXZAXX[3XX\6XX]4XX^BX=OLVkOYC:9ROOEJMCEXK=EGHCCXQAD_LE<VO6=0Ig==H?>OGED[QZ
_kH;B1BIBUEABZNoM1VQTBVfUmTPUJSAVXULVXTMWGPSZFW<NDViLLFM<BRiH2SaNASWMJH_LYVnJ2K59?HG:EE:5nT5:gQF>QOEX?E:URU;O@VEOeRIY7S<Y1GQ8mSgOA
Nd9;NS7BM41NFF7YMm4ZEO;BDD:TVYU:TmV4SeW0UTOYR]Y5S<YfSPXnUNNMTmWOUgVdW4VGV8^7VL\dVR[hV_ZiW1Z=TjY_TKZ4ShZVSI[6QETKBNK7XDP2TFYHS`YYVV
PXTGPKVNPBP^IBM?JMSGNBH@3>IE5WJN7SQe[bSU7bS14eRJ0`IFD`EUEnRID1F_?cT@FXTHMJCfG2FbGYIDHRM<HHP9G[RFF\VdCfDIKOEY?AWQOGSPJ9A[B1SnELS7NJ
GJAkTHLACQP0ROC=UQJhIQ[?IM]:BgKBG7XGC:>BQ>aUW^OnQ]K]ChBcK9DLM8DZR]Z9E7OJTZd?NdaILF_^XX56XXd]O5DLP`CoQhCUDL>_PY@]Nd?LL_?3JY?NID@HB4
=GIaChXXR8S8S=U4NfVIR@XX@<L5]aNP_YTXc9G<Z2QiBAUZG;XXcVQPbmC^ObUcZ2UIZPTm[CTX\7SZ]>ScX9S5X2RSWfP6V9GaPbURE4T;@VRjA6T;X<GmUYV=@JRQ^N
XXG]VjF6XXE^T[JNXXajXX_nUP_[NNZ\Q:OhP=\cKmO@O9QaJ]ROTjaQSiKeL^[gO4]oM6X9ElRjJLX<DoT>MhTKTWHWTnN:TENdUSL_RP=PNn;WKc;KIA<>GR=XFVBABH
FmHBEaJQFTM?FcOiFJQhEUSCDbAlFOTQOKU^HmV3N6VmO9V8NOTmP7W1OFWAO_S@C6TJCHU=CYHYA<GI@5Z?GohIC8YoO_n69RaaEJcmEXf3EGhmCX_oD_dk<Vb:=0gI==
i1>OikD[_V_ki5B1ngBUkoBZbAM1Z_TBZJUm\`UJ]oVX[dVX\cWG`]ZFZ4NDZGLLjc<B^GH2]ONA]YMJhQLYZBJ2f;9?hi:El65n];:g_j>QakX?l6UR\5O@ZkOe^gY7^G
Y4i_8m]IOAbL9;b]7Bd<1Njj7YcC4Zka;Bll:TZWU:\CV4]KW0[\OY^SY5^4Yf^4Y1[bNM\CWO[IVdZ<VG[8^7Zd\dZ^[hZQZiZ?Z=\FY_\eZ4]HZV]g[6_kTKnbK7]9YL
]PYYZZPX\iPKZbPB`RIBd1JM]iNBi03>gk5Wfb7S_K[b][7b^?4e^f0`gjD`k[En^gD1jQ?c]0FX\hMJmJG2jNGYglHRd4HHa7G[^jF\ZLCflgKOkW?AY3OL]`J9oUB1]B
EL^9NJifAk\hLAm_P0^aC=[_Jhg_[?gc]:nIKBj9XGn6>B`2aUXlP2_SK]mHBcf7DLd8DZ^SZ9l9OJ\Vd?bLaIdj_^b;DL`PCo_HCUld>_`W@]bL?LdQ?3fW?Ngl@Ho<=G
gOCh^8S=\<NfZgR@e;]ab`_Y\Xc9j4Z2_GBA[VG;_`bmmROb[MZ2[gZP\C[C\X\7]V]>]]X?^;X2^]Wfa:V9iOPb[^E4]5@V^FA6]5X<iCUY[3@J^_^NZFF6\UJN[`_[bb
Z\`6Oha3\ceCO@b7QafSRO\FaQ]GKedR[gb<]od:X9kDRjfdX<lAT>cHTK\YHW\BN:\kNd[]L_^`=PbB;WeM;Kgo<>i^=XjZBAnhFmhnEaf_FTd1FcaGFJ_HEU]mDboDFO
\_OK[RHm[=N6ZCO9[8NO\CP7Y_OGYROn^0C6\fCH\3CYhWA<ig@5"""
}
