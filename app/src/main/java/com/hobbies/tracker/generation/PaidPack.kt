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
        "titleboss" to "f96412b53003d926d1666f80bbb2d28b58966f5fe7d05a2419ff31fd66993a63",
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
        // D801 (D800 lab run): title bosses, 6 x 4 stages, v2 cut-outs at 640 px (owner: the 1024 px pack was too big to download).
        "titleboss-t1-1" to "8b63b6b6bd2baab6ea119fd5564f8caa702c60e1dcdb8585881dd821074d7c35",
        "titleboss-t1-2" to "ae3a4de531eb714959268faee8c5bf220214d4d5cd424491c3f82fecabeaa092",
        "titleboss-t1-3" to "0abcb52dab373bbfe5b10a86ad9def272936fa95b1324e89cdb80720a593f050",
        "titleboss-t1-4" to "39e5b423b830a60f78c7d6cb7c311b68f6facbf36afb46375f9ad90ee0730ebd",
        "titleboss-t2-1" to "6fc3e9c9a00c8dc51d6f83c37a7444d95216f5e80c7992b5faf39aa6d3c8175c",
        "titleboss-t2-2" to "3882683f5975e9874b39ce1480b413d074a4021a4db53ee82c1ff1f687c1b0a5",
        "titleboss-t2-3" to "224cbd2bd50a91889286f34339fa09d32f745b0a9910fadd68a42cd742bf0453",
        "titleboss-t2-4" to "bc318c85396b41ad4e358c0e806bd96db4e7dfebf549f99288f1ae8b976b52f1",
        "titleboss-t3-1" to "95b2e65c6a40197ee951bc7f64a5919fc809a04cc0703432d1a3dbad7f13d3b1",
        "titleboss-t3-2" to "1c2b459331cdf1e255c65a807f4d17f7a88530f6c46be9db65e356a0ca9a270e",
        "titleboss-t3-3" to "a1b064fb7520eb2124f3ecf21ad4f970685161354b23ffc601fee7f5fea8a0c0",
        "titleboss-t3-4" to "4353d1579b6495606e05a907e787dbf5f153722277ebcff56580d3e6e7527539",
        "titleboss-t4-1" to "092b8db5083896dcb2cbb1982898342a80c83a6c45e3cdde9dc51351a5927134",
        "titleboss-t4-2" to "7ac36047b8ffa312471c13ae0c70ac7bf645b8e0df3f58f71e25faf2c06fdfe6",
        "titleboss-t4-3" to "c52da3deddf8fcc2ef15cdb51c5e79588fd702f3519952febfa110c89de32c08",
        "titleboss-t4-4" to "51d6186ec3bc4b16e9b5e24a119d0ba2b0c357f8b21f68313933827bc0735a9a",
        "titleboss-t5-1" to "8df971bbafaf049af46e1e751d9b0bb3de0ae6c7b875cac569cd1ddf4accbd8e",
        "titleboss-t5-2" to "16005d0f08c36b1a1556a1480446beee9d322e0a88f714336ae2afc926ff098a",
        "titleboss-t5-3" to "98d7ca5e6cd53b4c097c0c3fb81eb63dfcbf42f40ffb41bf4f7374b0d0e669fb",
        "titleboss-t5-4" to "758f81f1a2b60adfc34f7c9f4fd8c56040a0e2590de51fa0210bf3b0bd6ee88d",
        "titleboss-t6-1" to "3cb0c658171c3d91af69a3da82efd0221024248d4a133a968592b15da7f29926",
        "titleboss-t6-2" to "bdfaefe7ca158894074ab0fab74a956e5b50446e750e07abf8dcd550ed545101",
        "titleboss-t6-3" to "87b0444d18ef1b8c3848d204ddbdbf094e88853882670f48e2b94019e23af998",
        "titleboss-t6-4" to "44fd89db949951502f508d6c894c6a016b64efa9503e7f6090a5857d95eab368",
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
