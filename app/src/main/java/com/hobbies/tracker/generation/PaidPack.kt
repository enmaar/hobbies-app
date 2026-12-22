package com.hobbies.tracker.generation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * P5-05b / P5-07b / P5-08b preparation (D375): a **paid picture pack** holds the owner-approved lab pictures of one set
 * (wardrobe looks, boss stages, companion looks + piece sheets), already cut out (D318) by `scripts/paid-pack.py` on a
 * private machine, each with the exact paid file's hash from its lab run's provenance record. The pictures never enter
 * the public repository (D317 route; owner card D376 pending); the owner imports a pack file.
 *
 * This file only READS and CHECKS a pack: nothing is stored, nothing touches the save, backups, sync or IDs. The import
 * into the app's picture library is [PaidImport] (D385); a real pack must hold exactly the owner-approved slots of its set,
 * each the exact approved paid file ([APPROVED]). Pure JVM (unit-tested); a phone check of the decoded
 * pictures comes in as [decodes]. A whole pack can be 60+ MB, so it is read from a [ZipFile] (random access): every
 * picture is streamed and checked once here, and the preview reads one picture at a time with [bytes] (checked again).
 */
object PaidPack {
    const val FORMAT = 1
    const val KIND = "hobbies-paid-pack"
    const val ROUTE = "lab-p5-paid"
    /** The tiny made-up pack of the Hobbies Test preview and the unit tests (`scripts/paid-pack.py --fixture`). */
    const val SYNTHETIC = "synthetic"
    /**
     * D801: "titleboss" = a title's own made-up boss in the 4 Home damage stages, "titlepet" = a title's own companion
     * (look + 4 piece sheets); which title each is for stays in the private pack ([Manifest.titleBosses], [Manifest.companions]).
     */
    val SETS = listOf("wardrobe", "boss", "companion", "titleboss", "titlepet")
    const val MAX_FILES = 40
    const val MAX_PICTURE = 12L * 1024 * 1024
    const val MAX_TOTAL = 160L * 1024 * 1024
    private val FILE = Regex("^[a-z0-9][a-z0-9_-]{0,47}\\.png$")
    private val HEX = Regex("^[0-9a-f]{64}$")
    private val WARDROBE = Regex("^wardrobe-(base|w[1-9]|a[1-3])$")
    private val BOSS = Regex("^boss-([a-z0-9]+(?:-[a-z0-9]+){0,4})-([12])$")
    private val COMPANION = Regex("^companion-(c[1-9])-(look|form[1-4])$")
    private val TITLEBOSS = Regex("^titleboss-(t[1-9])-([1-4])$")
    private val TITLEPET = Regex("^titlepet-(p[1-9])-(look|form[1-4])$")
    private val BOSS_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9 '\\-]{1,39}$")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Source(val variant: String, val run: String = "", val key: String, val logicalKey: String = "", val sha256: String, val profile: String)

    @Serializable
    data class Picture(
        val slot: String, val file: String, val sha256: String, val bytes: Long, val width: Int, val height: Int, val mime: String,
        val source: Source, val pieces: List<List<Int>> = emptyList(),
    )

    /** P5-08b (D386): which title a companion slot was painted for, and its rig template (the private slot map stays in the pack). */
    @Serializable
    data class PackCompanion(val item: Long, val plan: String)

    /** D801: which title a title boss slot (`t1`..) was painted for, and its made-up name (private, like the companion map). */
    @Serializable
    data class PackTitleBoss(val item: Long, val name: String)

    @Serializable
    data class Manifest(
        val format: Int, val kind: String, val route: String, val set: String, val tool: Int = 1, val pictures: List<Picture>,
        /**
         * Wardrobe packs (D385, ChatGPT F01): SHA-256 of the approved hero look picture the looks were painted from (the
         * hero pack's look, kept on the phone as the hero version's chosen look); must be [APPROVED_HERO].
         */
        val hero: String = "",
        /** Companion packs (D386): slot (`c1`..) -> the title and rig template it was painted for. */
        val companions: Map<String, PackCompanion> = emptyMap(),
        /** ChatGPT F01: a random 64-hex value inside the pinned digest ([canonical]), so the private parts can't be guessed from the pin. */
        val nonce: String = "",
        /** D801 title boss packs: slot (`t1`..) -> the title and the boss's name. */
        val titleBosses: Map<String, PackTitleBoss> = emptyMap(),
    )

    /**
     * ChatGPT F01: the exact approved content of a pack as one text: nonce, route, set, hero binding, every companion's
     * title and rig, every picture's slot, bytes, size, picture and paid-source hashes and piece boxes. Its SHA-256 must be
     * the pinned [APPROVED_PACKS] value of the set, so no binding fact can change while the pictures stay genuine.
     * Byte for byte the same as `canonical()` in `scripts/paid-pack.py`.
     */
    fun canonical(m: Manifest): String = buildString {
        append("hobbies-paid-pack-approved-v1\n")
        append("nonce=").append(m.nonce).append('\n')
        append("route=").append(m.route).append('\n')
        append("set=").append(m.set).append('\n')
        append("hero=").append(m.hero).append('\n')
        for ((cid, c) in m.companions.toSortedMap()) append("cmp=").append(cid).append('|').append(c.item).append('|').append(c.plan).append('\n')
        // D801: only title boss packs carry these lines, so every earlier pack's seal is unchanged.
        for ((tid, t) in m.titleBosses.toSortedMap()) append("tbs=").append(tid).append('|').append(t.item).append('|').append(t.name).append('\n')
        for (p in m.pictures.sortedBy { it.slot }) {
            append("pic=").append(p.slot).append('|').append(p.sha256).append('|').append(p.source.sha256).append('|').append(p.bytes)
                .append('|').append(p.width).append('|').append(p.height).append('|').append(p.mime).append('|')
                .append(p.pieces.joinToString(";") { b -> b.joinToString(",") }).append('\n')
        }
    }

    fun approvedDigest(m: Manifest): String = HeroPack.sha256(canonical(m).toByteArray(Charsets.UTF_8))

    /**
     * ChatGPT F01: the approved hero look the wardrobe looks were painted from (D197 pick, from the P5-04b hero pack; the
     * pack builder checks that the hero pack's reference is the wardrobe lab run's reference). A hash of a picture only.
     */
    const val APPROVED_HERO = "a71fcdb859ab101fcca1dc4096707fefdd94085c59851c1cc3fb83e88ab8e3ad"

    /** ChatGPT F01: set -> SHA-256 of the approved pack's [canonical] text (printed by `scripts/paid-pack.py`). */
    val APPROVED_PACKS: Map<String, String> = mapOf(
        "wardrobe" to "d12be83af3c31ed672d6d19522ce7c584c42c60392ec71c4853e366dc0c6906f",
        "boss" to "54b0f903cc637e9f971be6d7d57bd6b80efd9a12813e6aad9d8edee78e0c43d3",
        "companion" to "bd788a1af8b64a1db2a5c3174323a279dd480c3d3111ba0bb197408b78dee1ad",
        "titleboss" to "1b7aa2d3e94d99eccde9b41d3759b2629b1eeca11dabd8d7a688a23ed9dd21c9",
        "titlepet" to "d15f38d47bf096bb2ea49347665ba81415d4e4671647e64b7304627d855f2cc9",
    )

    /**
     * Review r1 (D385): the approved cut-outs themselves, pinned too. Slot -> SHA-256 of the exact picture in the pack (the
     * private builder is deterministic), so "the approved pictures" holds for the bytes the phone keeps, not only for the
     * paid file a manifest names. A rebuilt pack with other cut-outs needs a new pin (a code change), never a silent swap.
     */
    val APPROVED_PICTURES: Map<String, String> = mapOf(
        "wardrobe-base" to "90736d1374db24bbd135de962e8a28dc877882328389d69191d4c75dc7db3a49",
        "wardrobe-w4" to "43bb65092c26110cc3bacd399016ae3830e1728a8a44eca3e94bf41ed951a0da",
        "wardrobe-a2" to "fa02ae5a8d2cfbfa2a05ce16ce7ad51d61ca197cb0168876d42208da8f561304",
        "boss-chorus-gryphon-1" to "0cddc70bf27326859294f51bc69637df372f3d899e2b6ac82388c8092fbc6b77",
        "boss-chorus-gryphon-2" to "92e4137e0e238c1a5a7b28343f9b3cd8deca3c23aa137b6a0a6d57f2c2ce3135",
        "boss-brushstroke-kitsune-1" to "865ad01716c98827e6d57c70df4c7acf7f5d211dde58f71ac216d40a8ba44c90",
        "boss-brushstroke-kitsune-2" to "a8d9e330698b99c94b506a0ee9211dc42476497f4197736a6cfd42d755dc61a1",
        "boss-page-revenant-1" to "b933f09faaeafd4fc2f874f17fa0d47cabcef9f90454f506f0ac0ff61eed767b",
        "boss-page-revenant-2" to "5c4fedbb373fc0460070ae84d24b19f012b4c00efc298216c65bd65ba5c0aeae",
        "boss-save-point-warden-1" to "09a7d059057abacd4e501df8fc9845485b748d77052a77ea40f4bd493e8d9780",
        "boss-save-point-warden-2" to "f75633ee014e487c8f9aa4bcd652ab5c9cbaed66ecf7365e0091c465539c53ca",
        "boss-pixel-behemoth-1" to "29e1e947749670dde16613b7141718fd638998d00f9289875a47d1890bd75e22",
        "boss-pixel-behemoth-2" to "16065a53193fb4ee04f2caf4e42bf3139ef54ad49ea6bb5d39583820c780c78e",
        "boss-season-basilisk-1" to "28cb9976fa5a1f9814ccdd5f3edc59fb735a3f0a3f3d2b9d874618d179f7ddcb",
        "boss-season-basilisk-2" to "65d52af5712b590f8ccf1c1b8fac149fd6f3a7682a317fef90750e6c49ccb5c8",
        "companion-c1-look" to "1b2f3ed5b4590673f033f047f63296de54a668c982dcea6dec8aed2e5797b8ad",
        "companion-c1-form1" to "12574d4694f964bc0e33ade6af05e33bf4da6ac1b061ff5ed7abd4386276718e",
        "companion-c1-form2" to "3ecae21d7475399edc103ec83125cc56463d290c1461a8be227fa9bcc2fcc825",
        "companion-c1-form3" to "955e2f66cef1ebf51bd6fb59c19b2802f97e48765627d0c4ae11f5eed9fbccf9",
        "companion-c1-form4" to "bef8ed29e83ee94a07578dd98f6b2e4f8f94421458948e05570bd038b7dd788b",
        "companion-c2-look" to "b86e1ad68e9c87410b727d6e1105fced59e6e50581935a8eab6c500948f8fc6c",
        "companion-c2-form1" to "7d6f50b9944dd0adc0f9247b7aa0263951d92bf23b707c7c7a7dcfb14e4680e4",
        "companion-c2-form2" to "453bebfe73ab46d906e58316880047676aa3781df2ea713a66d5d9de982700ef",
        "companion-c2-form3" to "80b9d2258ff3768393bcb2e2815d4bd3613ed98258ea2603dab65e813867edf1",
        "companion-c2-form4" to "87c660e3494e4574b44954e2b9f8c308f75d8834f9c08694f5023ccf12e06ef2",
        "companion-c3-look" to "3379804c83648f953636bc3a0d53542c643ae9218eaca7ace03e71ae06f433ea",
        "companion-c3-form1" to "918ac3199b6ed41e2fc521dec1cd50e4dac60c6dd996d30c00a2d6ba80126536",
        "companion-c3-form2" to "f960cd516c69ec77f9a02fcf986ce06502dbe7970a0fa3be40df551e8a0dee69",
        "companion-c3-form3" to "faf28d9dc0e568f256a45fbb275e209ea0d426e9f210048a68b937eef792c3e8",
        "companion-c3-form4" to "a6023c5f4b3c5c8e77cb389e06ea22c58dd9afca35085671cefdd7c939bd3d86",
        "companion-c4-look" to "540d12249a33c8212031c0aabb098c4e4937b196aa685d4faa26da518a8ea59a",
        "companion-c4-form1" to "8e6912ad48dcb9ba4e8fdf53e7c3e086d70289ee4324ea8de6766c3c24ace8f6",
        "companion-c4-form2" to "01611736c2fa98a667f5c84855d438ab60de81912c96f455a8ac3201390ee51b",
        "companion-c4-form3" to "4fb9a77d80df72f9f2d4ec3741a5d50ab9bd57468eb5d701a43d8c179a170235",
        "companion-c4-form4" to "6095975fa557a8e582330d3485669ed18ae4f0344ff7b04d9df5c30d36708620",
        "companion-c5-look" to "6a10df246215e3d0202eeee252f5efc76fe6e01dc96db7e4d2ac113e4fa9e457",
        "companion-c5-form1" to "1bfd51b928e4cf85b4c72d25f42d0c2e73e83deab60986c8255c5e82c44fa8c1",
        "companion-c5-form2" to "53ba2258d7ef54aef77f14791ab4835f86e07186b341434c53a23456c5074644",
        "companion-c5-form3" to "d01cedb53e3bcb1f103fd3dbd145c5dcfa7dd1c2d96abe1d21427ba8f6e55ce3",
        "companion-c5-form4" to "4acd8472d109a33c8cff4b4b1c08c16a5d637a3cc15b3352e1a400b67389394c",
        "companion-c6-look" to "80c9d179e639ca17ce1fc2662fef8c464d1938d8135d7301d2c4a7a33a31f340",
        "companion-c6-form1" to "840fdc12fa9bdfbdd83b3857d364c7522060b137129f95757ad718ca68012e64",
        "companion-c6-form2" to "f107ab67a75b44c4eafb2856ef395eaec99216a2429517c1eeb40d05ae8abc43",
        "companion-c6-form3" to "f55447dec56d45bada763ed254dabd8027e18b9fad815082ba393a5434e63c32",
        "companion-c6-form4" to "6c05f97c47ba47c1c4020ef7a0c72c2ba1835de5fc2f89ce053a62c9a84d011f",
        // D801 (D800 lab run): title bosses, 6 x 4 stages, v2 cut-outs at 1024 px stored as palette PNGs (D823: sharp at Arena size; 8 MB pack, the 43 MB one was too big).
        "titleboss-t1-1" to "c0bda51fab39e9e318ca89c6b13f5fb85f0332d26ca4f16dfb38be6f77629b17",
        "titleboss-t1-2" to "b328e5477f66efe4ecc92beb4d82b1e6cd00030b45ece89e9f3d4b0792357bcd",
        "titleboss-t1-3" to "2efc88ba43cf6da7d436b9d7a2e76bd7a7dbdc93e85ac29c8ce084ffb95a96fa",
        "titleboss-t1-4" to "dacfaceb01e7ceb7778c77c2593578fd6ffcb8ff6ee9a523524ead5e65df3734",
        "titleboss-t2-1" to "4713f3a59497fb369b6382c26e502e4a863fc0d0fa88fa6b2dcd3e0bd2c8adad",
        "titleboss-t2-2" to "2ddf4a8e9152d262a32803c26df8478c1349d0e564886d7f89d1288ce46ab69a",
        "titleboss-t2-3" to "cb0564873ad5d521586259f2cc3a4a927fc8fa240973d070bc9c3868712bf47f",
        "titleboss-t2-4" to "57b610ced0fb6786b5742f6e491fa79b2d150752ade82287c15cea9c9a893311",
        "titleboss-t3-1" to "947594e9a1025f1dc2f206318f1dfd9a28d1bea18a8a507e96cfdfefc0170206",
        "titleboss-t3-2" to "6db6a71e8e2a39a30be62523d2ac50ad00ddf3147818fa1da058eb56820b3cfe",
        "titleboss-t3-3" to "1ce9f547b0d8e3bcb125b3f30d730dbde12946b26bbbe7a186145a6d2fd2db2b",
        "titleboss-t3-4" to "a0f605a6b6e157ad6771c9a1595020f98b31b118c6a6e439789b322845dbbbb3",
        "titleboss-t4-1" to "448a8bfa211dcd44502401a0568e726dc48a27cc3bfa48a4d9e34c7d91897eae",
        "titleboss-t4-2" to "e4124277c1fbabb8ff3b14ea1dba0a6c1938feefb0618876a21746e38656ae72",
        "titleboss-t4-3" to "6b8b098c9a716d17c31a95ad2add2a9b7a600e4d8ef14872fef7a9d5cb5e7815",
        "titleboss-t4-4" to "71d21063bd452f07ae9650529a6220fbcced57e34b3f6db6b23daf343a49f805",
        "titleboss-t5-1" to "690059b1f32016be0b5fb6c74c611b5b31eacdef8bc8fdf97a6f68875914da35",
        "titleboss-t5-2" to "cfd4b3566ccb0a756250f4423f08c1e2576ef7bc1e83c9ef80154772f4e69da6",
        "titleboss-t5-3" to "ae96ef167ece51c395f1b0b7302518f0f1133114fb519cc0273f768d28f51bc5",
        "titleboss-t5-4" to "a523807f9128d336cd6c66f58141b583f4f610eb4ded1970c71be22e778d2a73",
        "titleboss-t6-1" to "e6e2e2644ad9e6adba93b21b55c9e7708d5b882905a1c9eda87fadbccb347eb4",
        "titleboss-t6-2" to "b3de3a59209e3999ac04ccf1d418928edf6d57b5e66668927bb0974db15580b9",
        "titleboss-t6-3" to "4df1b1ea2eb410969ba279bffd8478a390287ef8e1b6090d6cdc25135ef46169",
        "titleboss-t6-4" to "2ceb019c44e3ddd1b740c7a32fda4b1d03ea818c060c5be7757a0bc13fadebd6",
        // D801: title pets (look + 4 piece sheets), v2 cut-outs at 960 px.
        "titlepet-p1-look" to "c821efbd8a0536c6e8ed13f4a4359aa65b185ccc93d812c100b49a47c496ff51",
        "titlepet-p1-form1" to "570fd589834cbb21fe2856ce0593d7f3359c506697c566a6d0c603b6848239d1",
        "titlepet-p1-form2" to "8c5852dc68194e74b8a0822078670f46dd907fe8bff13dbf73c43e834fae5c5d",
        "titlepet-p1-form3" to "27fe329c427dc40bd44b8b934eba083fd37973cd29b9844d27d660f97a7e5dc2",
        "titlepet-p1-form4" to "b38ab2794e2f339ab6d2a119b0751deeab3c7b485120cbeb3981d80df17b1535",
        "titlepet-p2-look" to "5ecb2cec61d901619d9b799e8cac7ad8adcd0e317fc6fc71776d128539c325aa",
        "titlepet-p2-form1" to "f2c56f15d5862241c06105d63ea53e2bb0e56ab336903a4fe9dd10d292e5d0d5",
        "titlepet-p2-form2" to "83e4e3c0806df8f391e9d72998bfdb40b8a45fb948b613a2314eb7a4a0182741",
        "titlepet-p2-form3" to "301034ee2fb41e91656b6655a1d9dcd720bcca65785743b84a6616b389399ffa",
        "titlepet-p2-form4" to "bd3583bada82d12e7f3bd7a22bec1194801560b0a35f71b54e956efef7ce29f3",
        "titlepet-p3-look" to "eb85f5cbdf797774b32f40efab76bb680c88e89d834c270d0312127f0c9d69d8",
        "titlepet-p3-form1" to "e24a1c4b11e8b04b2b024d3a72ccf67b518d37f27a24788505eea2d136341808",
        "titlepet-p3-form2" to "bf1a368ebfe1f23fe5dfeec75f11881554b34f5f394789772d94698cbfa2921c",
        "titlepet-p3-form3" to "34832787c8689be3102200a7f800b8ce7d2a5b72f80396f00bfe1ebeaa90c776",
        "titlepet-p3-form4" to "f89ade4d2eef7b83d25674244f9ae81f40881d68d8e8430bcaa23dacec8a1466",
        "titlepet-p4-look" to "83dc3584570903261c78a2855fc839fd37788e8a7d06d8c6d990150cb805bb3a",
        "titlepet-p4-form1" to "bbe01fdb72ce7fd44ab0211eb543b56fbd50de92e2ad05d134b4767a06605c0e",
        "titlepet-p4-form2" to "5eb780d6dd5cf24604c8a2b14ae0fb7669f3cafdf21df62f996e70119bc311c3",
        "titlepet-p4-form3" to "0c7533f5453625be8e9e598a9301f4f3ba8a68521bc19137a292d2a62633e3d5",
        "titlepet-p4-form4" to "ea662aa2b8a8c57deb2d99aff2392062f0500c8b18cfec66c328f8ddd17d63c0",
        "titlepet-p5-look" to "cbb9829a45bb46c1f782281c77712f6599a6c76157f359b40e5fb72ab9382ee6",
        "titlepet-p5-form1" to "bbfa8a0ac405a815d383386b53498d8c75c9fcb242b5f18898bfabc97b7f1025",
        "titlepet-p5-form2" to "481d528dfcdf0faa72f85ddb1fc1bbceca2536f705fa47eeaea04f3bc4e4a910",
        "titlepet-p5-form3" to "cb341430781871432542835b9a0b954a2ad518fa4509561804194315b7e69ce1",
        "titlepet-p5-form4" to "b175728099c47ea5e3c230f948812198a216185125e875767ce88f28d4864005",
        "titlepet-p6-look" to "28fd68c16fa9c4f1516c194ff2b0ae980516c83c9ae2b3c664e37fe9d76a03af",
        "titlepet-p6-form1" to "141ded54eb583cdd8f7ea79543240ecd7514e1faa6bf633caa65f1fa68fc863c",
        "titlepet-p6-form2" to "d218baa15cccdcbedaa97ce406dd93a6c3f78b4c9fe39cb28e3a8fd9679b0d4e",
        "titlepet-p6-form3" to "3cc6f479b896f90fe1e91bf395fe41a379cc8ecb4d26f31c31096c3328df29bc",
        "titlepet-p6-form4" to "fda6a6414410430981dffdd440c5547ded1e3751d530692af798da581f4d0ce9",
    )

    /** The rig templates a companion picture may be painted for (`BodyPlan` names). */
    val PLANS = setOf("QUAD", "BIRD")

    /**
     * D385 (paid picture import): the exact owner-approved set, pinned. Slot -> SHA-256 of the paid lab output it was cut
     * from (D204 wardrobe, D330 boss stage 1, D332 boss stage 2 repaint, D331 companions; = the run's provenance and
     * journal hash). A real pack holds exactly the slots of its set, each from exactly this paid file; nothing else is
     * ever imported. (Hashes of the paid files only: no picture or title is in this public file.)
     */
    val APPROVED: Map<String, String> = mapOf(
        "wardrobe-base" to "d59e224852883c82ed11c20902fbe4985cfd585b3244af8c46b04e1da87de704",
        "wardrobe-w4" to "bb4f5090028e181efc065d3928f91f421b5aa84585464ac352c028b2560650bd",
        "wardrobe-a2" to "8d255f592a16a4acc994ca2edc5197acb48300cff8b0eb4e511851a33e11d92f",
        "boss-chorus-gryphon-1" to "f0a0590a0f0c51d12789093290f40fb3abf7590f2f5e2423529a03535e1c2c7d",
        "boss-chorus-gryphon-2" to "456d8d47760ee34c99491ba7b3d0777a580672e42aeb8038641077862b42d0e5",
        "boss-brushstroke-kitsune-1" to "ec4d06786a091fa9aa93b30ad2e91e9e10318a9da1e323d391fd8ac65d3b72a7",
        "boss-brushstroke-kitsune-2" to "19c5beb660b50e6e5092f755cc3558e145a4ca692be763ef27832d35830af5bc",
        "boss-page-revenant-1" to "93b419b9b418fdb1a2dcff7be50124e99472344078d1e6a833f514aacd4ba195",
        "boss-page-revenant-2" to "f8cc339a129efab7037830b8fe32d8614c96e0f5e674e23ba3f8c6c57bbdcbf8",
        "boss-save-point-warden-1" to "d540a69c408b6da7b91ac699816703e6e58f71ea8dc521f31c0dd81e5f8bd9da",
        "boss-save-point-warden-2" to "906db92878b6f1582f683e2f8ce9afab36e5e66ffaa800f52ab5358695a3b03a",
        "boss-pixel-behemoth-1" to "6ca62a1dd89f8e304c47d978d05048892c52bf2be225f59ef1f83dd2da4a7c37",
        "boss-pixel-behemoth-2" to "18f91ee785218563344c24df9a429c880aae6d2a6d832dbd79596d093a77fcf0",
        "boss-season-basilisk-1" to "5991514c001c7a85ce15e0c55e127466f5763e18b067a1cd8d5bf510a61e0e64",
        "boss-season-basilisk-2" to "3e39bc24105e05d010caf3b0a5dc6e47d99125977ccaa1fe01fc48a01a71abdd",
        "companion-c1-look" to "d0f0d2a34427a665796ad4fe92fac3ec52aee2f1b89321862bde3196e3719c97",
        "companion-c1-form1" to "a093bf8edca608da956ce10c42397711f33873e3ae74bfe8f9d689805b2d686a",
        "companion-c1-form2" to "933b5c5a378de0565a9b54636066650600fbc8f1ac2eea820e8c4477f395392f",
        "companion-c1-form3" to "483f6807c34367d241a2bfc625495a1c0c9150fa5531d282dd0b3ec6f9fd9d55",
        "companion-c1-form4" to "b5e4e72ed592da920aa038df65192146b904930e8c400379c636c2486eaaab11",
        "companion-c2-look" to "6183c9add56846153ac5a670abfea922dce8007862abe86473e95635bdb1239d",
        "companion-c2-form1" to "f8006d80163633d67abef49f52f12628f5ef6e973fc406a6edd7eba57a93d83f",
        "companion-c2-form2" to "aa1765d26006800e598118612cb9b9bfa0a5cfaf8c97834df8e1413ac31dc2d3",
        "companion-c2-form3" to "ac15f25a4b1ddf91544e12b2ab4f9ebee3daf3f763dafabec9f89180c93e8e7c",
        "companion-c2-form4" to "9dd96c76cad503a87e56001facab1b0f6eb866e4c259cb2b0f0069de1ea374e3",
        "companion-c3-look" to "3f181445d1203d04e58714e85f9ad150f8c4c7cecc881be8dbf385158b4b045e",
        "companion-c3-form1" to "150cf5c228186945a92fd054bfa376d87f4256a00a5a35f57b9c80f895480a56",
        "companion-c3-form2" to "3c94c9f656a2f7f28d5da99c8e9f692c8524055a54d48c3a58cc076e01e26dd5",
        "companion-c3-form3" to "62c3877a37931f7022dfacd70126b14d61860ac8f669b8cc3261d38fbde93f38",
        "companion-c3-form4" to "691362056f4ec7df932d0eb7d5bf503aebead55210d7b28f5ef6f694d2400afe",
        "companion-c4-look" to "2f2d7da98b9c5eaa13091ddd8847da90b5b465b485fdc8c22d893c9b72c43e20",
        "companion-c4-form1" to "fd98f297a5c1818c877f03a6f8ee87fc3eb14327c2a7aa40e0b934e97129cc25",
        "companion-c4-form2" to "15d316d0363ade24a23239a0db7c755feda963218b9c6e0bea6c5257be93fc95",
        "companion-c4-form3" to "34a5be4bf5043992c37d05f2be7356a3e84dd52e5ad3204131c896ec5eb3e736",
        "companion-c4-form4" to "b124b6fa40f0a43caa97257406e1f00a4737a7df31ffa14ef979b2464b37389b",
        "companion-c5-look" to "0705f65712f898f313e238a10e024571e40a0b761bbca3d93de57617f5ac5e61",
        "companion-c5-form1" to "29b379be4f7fb1627a75c746a49c3d59a254840d8876a9e8241a45be12802b9e",
        "companion-c5-form2" to "2a110948ca0dc7e6cbae36217fb9964ba5340c71fcee3a9d882e2eb1951801a9",
        "companion-c5-form3" to "3f6ad1d9195a21fb3630d12861118cf6ed69d22d673cbc1e8641392b4c916cf7",
        "companion-c5-form4" to "b45a050a2d6dccdd8494cd70dfa2703da360511f9a3b2b1713510afdb57cd802",
        "companion-c6-look" to "713fbc699baf9ecc604f9d214e18e74cb60f553ab4a75ed888b8900333cb6035",
        "companion-c6-form1" to "07ced86eab3d5c522d8d278ce40fefe5aa031c10de5c542c7ddf20f7e3a4f216",
        "companion-c6-form2" to "095eb4f17d114def136f23505802bb7106ca38cc86dcbf24a877b6a5f5020a86",
        "companion-c6-form3" to "49ebfaf6a2065c2d74a3fc2363fb51709aff1888c8ddd463e965b77d53557d14",
        "companion-c6-form4" to "176129f0803aab2bab0d1191262fb30b13814f908044920c10a2d5d406a0ca0a",
        // D800 lab run p8-ta-1/2: title bosses (which title each is for stays in the private pack).
        "titleboss-t1-1" to "9d6e1bb1ca48a4d22fe30b4c0776f7e0485feab02d90c567b4d0e0d0cc40e904",
        "titleboss-t1-2" to "750713a73388401bde67fe232f9bf336b443435da27beb8a40df04b7209451a3",
        "titleboss-t1-3" to "d598f4df994c8a4452825d9b8e88fa10b89ae102065f41b991c38ffc29234555",
        "titleboss-t1-4" to "8cd91da5d65a05f140df91da219dfdc96e6cf58c73067d5874284887997e609e",
        "titleboss-t2-1" to "4bd7c404f0967c62f4c717cd8a1ff64380471e90a3d09343e51de4fc3c2dd47c",
        "titleboss-t2-2" to "c5a78fcd9094a8b76185e87cbac45874f05d7ef9231fb9f1473c07979fc9c9ef",
        "titleboss-t2-3" to "4f9b00ece6d11a0b2db8629a7259090630d71de3bf6479e41176d4fa9b481cd6",
        "titleboss-t2-4" to "dbebc4fa0d45c027ccbd341007a05bd332699cb3cd566eb4e48a994700a592db",
        "titleboss-t3-1" to "103986b9588544d64c87ef3f764d5e6dba2d1c95207b8cb0b5ca43d54f2f547b",
        "titleboss-t3-2" to "ebf62ddf05d76662373f7cc1398456700891c0fb8ac6eac2a32101928b9aba4b",
        "titleboss-t3-3" to "e017daf007b83e94eaba864d50df1e72d5c4a3a085477b5adbc58e7cd4ada8ea",
        "titleboss-t3-4" to "7c1e5ab767d308fc756a6a3264121cca512d49d6a14beb92af0a806e10866162",
        "titleboss-t4-1" to "bf3f956402e56974f38ed1258eea8a58a3a322fa209e66bf0db9b86b3066bafb",
        "titleboss-t4-2" to "4eaf77162052b5966421e385a15be54e82bed29a9f932e25ef05ddf0b049023c",
        "titleboss-t4-3" to "b75759695d398f6e5880734503f593968fc719eaec84dbc0500bbc6cdc1276f2",
        "titleboss-t4-4" to "8428264ba337c6b06b402aede51c146dea46c5487838fcabea313ebd5e7b682e",
        "titleboss-t5-1" to "9632d39ec5a6d260ff7ab595bd8062c448af92884f26f6153b950a1e88c1ed3f",
        "titleboss-t5-2" to "68bcee844c78d527fecf28d7c710997458b7f840a392469e41379762c368c751",
        "titleboss-t5-3" to "28eabbbc63423cd52d5914468ada81dfed88f52bc01e304254ee7441c34ef976",
        "titleboss-t5-4" to "653504cfdbcc5ccc34e244417bd87f3b8791c683537f9fa5c6c0758109e8f500",
        "titleboss-t6-1" to "1258d4973f4e43b57a7fe31bd92e9c45ad4663dccc19c8cbcc4a9d902e3ef1bb",
        "titleboss-t6-2" to "1b01a02ac71e3774609a3954a81ece49f512a5980b3919fa236ccdf4c510110a",
        "titleboss-t6-3" to "9be660f517067d951dccc18b0c5a7c8b4d67733ff1e9405ece826bb300f2595d",
        "titleboss-t6-4" to "44951aec335b778876e795c7ec26d5936a1c1e7dcc01e63b964252bf16d00c14",
        // D800 lab run p8-ta-3/5: title pets (p4 = tp7; tp4 was refused for lack of provider credit).
        "titlepet-p1-look" to "4bc94cae438fa8aa3b9848346c82a26f3f318eab286e4056e9fad73777048af4",
        "titlepet-p1-form1" to "6c056fc0652cbf8d2c9c4cd61e600c79a1dacd7251e7f20708221feacf615177",
        "titlepet-p1-form2" to "c2e5d63f7ff1a60bb1c096ae7c128c42ea8cf411dd6b94f21143e19eaecaa3b2",
        "titlepet-p1-form3" to "a71ab88fcad1a251b5fecf34a8bcce0e4790dc6563e951bd1efc9fbebd18ec1e",
        "titlepet-p1-form4" to "232659783cdbf0a5c5c14252b6d80d8715f02142258e9741d76a8144df0ede73",
        "titlepet-p2-look" to "0df1a9e0ebbb7ded00ed8f35eb68a8f136613e72e1ab7e0ca5d73a5bf5261055",
        "titlepet-p2-form1" to "641b21bcc7408ad242363411ee957c4ed6b6018461c10c82a052fe810482a8cf",
        "titlepet-p2-form2" to "e86f2c45482eba78804b4aa37331fd83fbb4ded69b2f5bccc6939aee881ff523",
        "titlepet-p2-form3" to "fd30d4fd45f1b6808f751f86441a8a318f809cb51f3ad56a1619c4c8b60049c4",
        "titlepet-p2-form4" to "1382e80ce731a487036ea1fa4478a53b84b9916ddb50377f80a02558af7d79ae",
        "titlepet-p3-look" to "da3898364af72465b1bdc05287e04fefecde6d6385b58404f0de7fda184691fc",
        "titlepet-p3-form1" to "d7718152901613c04f92bafbb6cb2fe6de0cbc693ad21dda18003bf1642f03ed",
        "titlepet-p3-form2" to "be78e42ac4aa15c6fbcf8b8198aa270568c897a0e7fce8ad21552aa3d2558790",
        "titlepet-p3-form3" to "62e1f81a378888e9a4114461729d6a2337bd4907b8c63cd315c23e5a8b30c7ed",
        "titlepet-p3-form4" to "feb61e1e6e629523a139661161d693baae9ddfb1eae3a52013145f65525db3d0",
        "titlepet-p4-look" to "13a4e62d65654f243de717a38daf55c017327b3803782001ebdbb55cb33d90a1",
        "titlepet-p4-form1" to "ecec72b5f5286f0b1c2811a3ce7d294ee303f1e8599889728e41132aa9ee986d",
        "titlepet-p4-form2" to "3666d9300687f45d48ebdc3c8c9f209cc7d3c4082f753a59eba4dc018abde994",
        "titlepet-p4-form3" to "8e14d9b31354a077644970ecb0b750ac77ede66fdfc777f38b69bfa0b1b95e69",
        "titlepet-p4-form4" to "49be3b19480f08ab6f1b14ced0eb8d61e9fa4123e6c03c5799819df865c9bcb6",
        "titlepet-p5-look" to "1d86c97d8362b422c6021454398d3c9fac41fce5a3006e6316e3f9e041bc0e6d",
        "titlepet-p5-form1" to "34e635cdf313b440cf241384e80c17a4c9a3019333eb2d4d5eda68fc575a5f66",
        "titlepet-p5-form2" to "2d0c6c176e679f6842513cb44a57667caaf8ce8c48fbbb6077207a7f54416872",
        "titlepet-p5-form3" to "ecbb2d3f38f9ba20d67a5f869666680ef3f9e6cb0ac7dbcc6040d6295f71a5a3",
        "titlepet-p5-form4" to "cb2ae5fe10648e89296c21253cb98a982eb258f387430ca166baaf01386f2a2d",
        "titlepet-p6-look" to "7e549cbcd6e37f81f741d079d9851f040cba8c39d86d23c194800a2974011bbf",
        "titlepet-p6-form1" to "529d4f87e51e1b840fc27f420b32e5680b5b1c41e06bff8ad18d61119eae37c5",
        "titlepet-p6-form2" to "2ce841e8d7d8c2b90cefbd5432be4125c15e7db5ba6d392bea2e8abeb5211dc2",
        "titlepet-p6-form3" to "b549ad788468979c8ef308753e21711cb18112997404f5e7cbce5fca47e952cd",
        "titlepet-p6-form4" to "ed7a088be528e4dc85c442f8c6c4cf747ce4d00592837fa523d1dffe789be416",
    )

    /** Which set a slot belongs to, or null for an unknown slot. */
    fun setOf(slot: String): String? = when {
        WARDROBE.matches(slot) -> "wardrobe"
        BOSS.matches(slot) -> "boss"
        COMPANION.matches(slot) -> "companion"
        TITLEBOSS.matches(slot) -> "titleboss"
        TITLEPET.matches(slot) -> "titlepet"
        else -> null
    }

    /** A boss slot's creature (slug, e.g. "save-point-warden") and stage (1 or 2), or null. */
    fun boss(slot: String): Pair<String, Int>? = BOSS.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /** A companion slot's id (c1..c9) and picture ("look" or "form1".."form4"), or null. */
    fun companion(slot: String): Pair<String, String>? = (COMPANION.matchEntire(slot) ?: TITLEPET.matchEntire(slot))?.let { it.groupValues[1] to it.groupValues[2] }

    /** D801: a title boss slot's id (t1..t9) and stage picture (1..4), or null. */
    fun titleBoss(slot: String): Pair<String, Int>? = TITLEBOSS.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /** D801: the pack's title bosses (id -> its four stage slots in order). */
    fun titleBosses(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> titleBoss(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { titleBoss(it)!!.second } }

    /** The pack's bosses (creature slug -> both stage slots), companions (id -> look then forms), in a stable order. */
    fun bosses(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> boss(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { boss(it)!!.second } }

    fun companions(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> companion(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { s -> companion(s)!!.second.let { if (it == "look") "0" else it } } }

    /**
     * What is wrong with a manifest, or null. Real packs (route [ROUTE]) hold one set and are whole: each boss has both
     * stages, each companion its look and four piece sheets. Every picture is a PNG cut-out with its source's paid hash.
     */
    fun problem(m: Manifest, allowSynthetic: Boolean = false, approvedPacks: Map<String, String> = APPROVED_PACKS): String? {
        val slots = m.pictures.map { it.slot }
        val real = m.route == ROUTE
        return when {
            m.format != FORMAT || m.kind != KIND -> "This picture pack is from a newer or other app version."
            !real && !(allowSynthetic && m.route == SYNTHETIC) -> "This picture pack comes from an unknown picture route."
            real && m.set !in SETS -> "This picture pack holds an unknown set."
            m.pictures.isEmpty() || m.pictures.size >= MAX_FILES -> "This picture pack is empty or too large."
            slots.distinct().size != slots.size || m.pictures.map { it.file }.distinct().size != slots.size -> "This picture pack is damaged (a picture is in it twice)."
            m.pictures.any { setOf(it.slot) == null || (real && setOf(it.slot) != m.set) } -> "This picture pack holds a picture of an unknown kind."
            m.pictures.any { p ->
                p.file != "${p.slot}.png" || !FILE.matches(p.file) || !HEX.matches(p.sha256) || p.bytes <= 0 || p.bytes > MAX_PICTURE ||
                    p.width !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE || p.height !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE ||
                    p.mime != "image/png" || !HEX.matches(p.source.sha256) || p.source.profile !in (if (m.set.startsWith("title")) setOf("grey-v2", "green-v2") else setOf("grey", "green")) || p.source.key.isBlank() || p.source.variant.isBlank()
            } -> "This picture pack is damaged (a picture's details are wrong)."
            m.pictures.any { p ->
                val sheet = companion(p.slot)?.second?.startsWith("form") == true
                (sheet && p.pieces.isEmpty()) || (!sheet && p.pieces.isNotEmpty()) || p.pieces.size > 12 ||
                    p.pieces.any { b -> b.size != 4 || b[0] < 0 || b[1] < 0 || b[2] <= 0 || b[3] <= 0 || b[0] + b[2] > p.width || b[1] + b[3] > p.height }
            } -> "This picture pack is damaged (a piece sheet's pieces are wrong)."
            bosses(m).values.any { it.size != 2 } -> "This picture pack is missing a boss stage."
            titleBosses(m).values.any { it.size != 4 } -> "This picture pack is missing a boss stage."
            real && companions(m).values.any { it.size != 5 } -> "This picture pack is missing a companion picture."
            // D385: a real pack is exactly its set's approved pictures, each cut from exactly the paid file.
            real && slots.toSet() != APPROVED.keys.filter { setOf(it) == m.set }.toSet() -> "This picture pack doesn't hold the approved pictures."
            real && m.pictures.any { APPROVED[it.slot] != it.source.sha256 || APPROVED_PICTURES[it.slot] != it.sha256 } -> "A picture in this pack isn't one of the approved paid pictures."
            real && m.set == "wardrobe" && !HEX.matches(m.hero) -> "This picture pack doesn't say which hero it was painted for."
            real && m.set == "wardrobe" && m.hero != APPROVED_HERO -> "These hero looks weren't painted for the approved hero."
            real && m.set != "wardrobe" && m.hero.isNotEmpty() -> "This picture pack is damaged (a hero for the wrong set)."
            m.companions.keys != companions(m).keys && (real || m.companions.isNotEmpty()) -> "This picture pack doesn't say which title each companion is for."
            m.companions.values.any { it.item <= 0 || it.plan !in PLANS } || m.companions.values.map { it.item }.distinct().size != m.companions.size ->
                "This picture pack is damaged (a companion's title is wrong)."
            // D801: every title boss names its title (once) and a plain made-up name; no other pack carries any.
            m.titleBosses.keys != titleBosses(m).keys && (real || m.titleBosses.isNotEmpty()) -> "This picture pack doesn't say which title each boss is for."
            m.titleBosses.values.any { it.item <= 0 || !BOSS_NAME.matches(it.name) } || m.titleBosses.values.map { it.item }.distinct().size != m.titleBosses.size ->
                "This picture pack is damaged (a boss's title is wrong)."
            real && !HEX.matches(m.nonce) -> "This picture pack is damaged (no approval seal)."
            real && approvedDigest(m) != approvedPacks[m.set] -> "This picture pack isn't the approved one (its details were changed)."
            else -> null
        }
    }

    /** A checked pack, kept as its file: the manifest, plus [bytes] to read one picture again (re-checked). */
    class Pack(val file: File, val manifest: Manifest) {
        fun picture(slot: String) = manifest.pictures.first { it.slot == slot }
        /** The picture's bytes, read again from the pack file and checked against the manifest (never trusted twice). */
        fun bytes(slot: String): ByteArray {
            val p = picture(slot)
            val b = ZipFile(file).use { z -> z.getEntry(p.file)?.let { e -> readBounded(z, e, p.bytes) } } ?: throw IOException("A picture is missing.")
            if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256) throw IOException("A picture changed since the check (${p.slot}).")
            return b
        }
    }

    private fun readBounded(z: ZipFile, e: java.util.zip.ZipEntry, max: Long): ByteArray = z.getInputStream(e).use { i ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("A picture in this pack is larger than it says.")
        }
        out.toByteArray()
    }

    /**
     * Reads and checks the pack in [file]; throws [IOException] with a plain reason. Never writes anything.
     * Every picture: exact length and SHA-256, PNG header size, whole-picture decode (chunks, CRCs, data length), an alpha
     * channel (D318: always a cut-out), and [decodes] (the phone: a real decode with see-through corners) answers true.
     */
    fun read(file: File, allowSynthetic: Boolean = false, decodes: (ByteArray, Picture) -> Boolean = { _, _ -> true }): Pack {
        if (file.length() > MAX_TOTAL) throw IOException("This picture pack is too large.")
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("This isn't a picture pack (not a zip file).") }
        zip.use { z ->
            val names = z.entries().toList()
            if (names.size > MAX_FILES) throw IOException("This picture pack has too many files.")
            if (names.any { it.isDirectory || (it.name != "manifest.json" && !FILE.matches(it.name)) }) throw IOException("This isn't a picture pack (unexpected file in it).")
            if (names.map { it.name }.distinct().size != names.size) throw IOException("This picture pack is damaged (a file is in it twice).")
            val me = z.getEntry("manifest.json") ?: throw IOException("This isn't a picture pack (no manifest).")
            val m = runCatching { json.decodeFromString(Manifest.serializer(), String(readBounded(z, me, 1024L * 1024), Charsets.UTF_8)) }.getOrNull()
                ?: throw IOException("This isn't a picture pack (no readable manifest).")
            problem(m, allowSynthetic)?.let { throw IOException(it) }
            if (names.any { e -> e.name != "manifest.json" && m.pictures.none { it.file == e.name } }) throw IOException("This picture pack has an unexpected file in it.")
            var total = 0L
            for (p in m.pictures) {
                val e = z.getEntry(p.file) ?: throw IOException("This picture pack is missing a picture (${p.slot}).")
                val b = readBounded(z, e, p.bytes)
                total += b.size
                if (total > MAX_TOTAL) throw IOException("This picture pack is too large.")
                val head = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
                if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256 || HeroPack.mimeOf(b) != "image/png" ||
                    head == null || head.mime != p.mime || head.width != p.width || head.height != p.height)
                    throw IOException("A picture in this pack doesn't match its check (${p.slot}).")
                if (HeroPack.decodeProblem(b, p.mime) != null) throw IOException("A picture in this pack is damaged and can't be shown (${p.slot}).")
                if (!HeroPack.hasAlpha(b)) throw IOException("A picture in this pack isn't cut out: it would show in a box (${p.slot}). Build the pack again.")
                if (!runCatching { decodes(b, p) }.getOrDefault(false)) throw IOException("A picture in this pack is damaged or not cut out cleanly (${p.slot}). Build the pack again.")
            }
            return Pack(file, m)
        }
    }
}
