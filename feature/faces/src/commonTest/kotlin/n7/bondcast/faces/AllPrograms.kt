package n7.bondcast.faces

internal fun allPrograms(isLight: Boolean): Map<ArtKit, List<ProgramSpec>> = ArtKit.entries.associateWith {
    when (it) {
        ArtKit.VOMIT -> VomitPrograms(isLight)
        ArtKit.HOLE -> HolePrograms(isLight)
        ArtKit.GUM -> GumPrograms(isLight)
        ArtKit.MIDAS -> MidasPrograms(isLight)
        ArtKit.CRAZY -> CrazyPrograms(isLight)
        ArtKit.RAGE -> RagePrograms(isLight)
        ArtKit.CRY -> CryPrograms(isLight)
        ArtKit.TIPSY -> TipsyPrograms(isLight)
    }.all
}

/** FNV-1a, 64 бита: столько же пишет рядом с переводом на Metal feature/faces/metal.py. */
internal fun ProgramSpec.fingerprint(): ULong =
    (header + vertex + header + fragment).fold(0xcbf29ce484222325uL) { mark, char -> (mark xor char.code.toULong()) * 0x100000001b3uL }
