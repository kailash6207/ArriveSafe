package com.example.myapplication

/** Local place names and published map pins for the townships, independent of the map tiles. */
internal object TownshipPlaces {
    private val localities = setOf("anupuram", "kalpakkam", "sadras", "pudupattinam")
    private val genericTerms = setOf("india", "tamil", "nadu")

    private data class Entry(
        val place: PlaceResult,
        val area: String,
        val aliases: List<String>,
        val labelNearbyPin: Boolean
    ) {
        private val names = aliases.map(PlaceNames::words)
        private val context = PlaceNames.words("$area ${place.address}")

        fun matches(query: List<String>): Boolean = names.any { name ->
            query.any { term -> term !in localities && term !in genericTerms && name.any { matchesWord(it, term) } } &&
                query.all { term -> (name + context).any { matchesWord(it, term) } }
        }

        fun exactMatch(query: List<String>): Boolean =
            names.any { name ->
                query.sorted() == name.sorted() || query.sorted() == (name + PlaceNames.words(area)).distinct().sorted()
            }

        fun extraWords(query: List<String>): Int =
            names.minOf { name -> name.count { it !in query } + query.count { it !in name } }
    }

    private fun matchesWord(word: String, term: String): Boolean =
        if (term.all(Char::isDigit)) word == term else word.startsWith(term)

    private fun entry(
        name: String,
        area: String,
        lat: Double,
        lon: Double,
        vararg aliases: String,
        approximate: Boolean = false,
        labelNearbyPin: Boolean = !approximate
    ): Entry {
        val postcode = if (area == "Anupuram") "603127" else "603102"
        val locality = if (area == "Sadras") "Sadras, Kalpakkam" else area
        return Entry(
            PlaceResult("$name, $area", "$locality, Tamil Nadu $postcode, India", lat, lon, isApproximateArea = approximate),
            area, listOf(name) + aliases, labelNearbyPin
        )
    }

    private val entries = listOf(
        // Anupuram: public venue listings, GSO facility names, and the AIC–HBNI office address.
        entry("NESCO Office", "Anupuram", 12.5630594, 80.1286521, "Nuclear Employees Sports and Cultural Organization"),
        entry("Atomic Energy Central School", "Anupuram", 12.5613992, 80.1290954, "AECS"),
        entry("SRI Guest House", "Anupuram", 12.5659918, 80.1279161),
        entry("Convention Centre", "Anupuram", 12.5661993, 80.1284958, "Convention Center", "Community and Events Centre"),
        entry("DAE Dispensary", "Anupuram", 12.5653681, 80.1267725),
        entry("Apollo Pharmacy", "Anupuram", 12.5654116, 80.1267981, "Apollo Pharmacy at DAE Dispensary"),
        entry("Indian Bank", "Anupuram", 12.562469, 80.128901, "Indian Bank Anupuram Township Branch",
            "Indian Bank Anupuram Township", "Near Bhavini Gate"),
        entry("Shopping Complex", "Anupuram", 12.5608563, 80.1279695, "Main Shopping Complex", "Shopping Centre", "Shopping Center"),
        entry("Science Park", "Anupuram", 12.5625901, 80.1286135),
        entry("Medicinal Garden", "Anupuram", 12.563959, 80.1234784, "Medicinal Park", "Medicinal Plants Garden"),
        entry("Children's Park", "Anupuram", 12.5629829, 80.1309091, "Childrens Park", "Children's Play Area"),
        entry("Creche", "Anupuram", 12.5625231, 80.1268074, "Crèche", "DAE Creche", "DAE Childcare Centre"),
        entry("AIC-FAST", "Anupuram", 12.5661993, 80.1284958, "AIC IGCAR FAST Foundation", labelNearbyPin = false),
        entry("DAE Township", "Anupuram", 12.5612595, 80.1246489, "Anupuram Residential Township", approximate = true),

        // Kalpakkam and Sadras: public venue listings, school directories, and OpenStreetMap.
        entry("NESCO Office", "Kalpakkam", 12.5070023, 80.1585787, "KRC", "Kalpakkam Recreation Centre", "Kalpakkam Recreation Center",
            "Nuclear Employees Sports and Cultural Organization"),
        entry("AECS No. 1", "Kalpakkam", 12.497295, 80.159501, "AECS 1", "AECS1", "Atomic Energy Central School 1", "Atomic Energy Central School No 1"),
        entry("AECS No. 2", "Sadras", 12.516423, 80.16145, "AECS 2", "AECS2", "Atomic Energy Central School 2", "Atomic Energy Central School No 2"),
        entry("Kendriya Vidyalaya No. 1", "Kalpakkam", 12.4991964, 80.1592246, "KV 1", "KV1", "Kendriya Vidyalaya 1"),
        entry("Kendriya Vidyalaya No. 2", "Sadras", 12.515559, 80.1610931, "KV 2", "KV2", "Kendriya Vidyalaya 2"),
        entry("DAE Hospital", "Kalpakkam", 12.5037319, 80.159635, "Atomic Energy Hospital"),
        entry("Apollo Pharmacy", "Kalpakkam", 12.5039181, 80.1589121, "Apollo Pharmacy at DAE Hospital"),
        entry("Multipurpose Hall", "Kalpakkam", 12.5021207, 80.1587975, "MPH", "DAE Multipurpose Hall"),
        entry("DAE Swimming Pool", "Kalpakkam", 12.5082201, 80.1604963, "Township Swimming Pool", "NESCO Swimming Pool"),
        entry("NESCO Open Air Theatre", "Kalpakkam", 12.5059885, 80.1576392, "Open Air Theater", "Outdoor Movie Screening Area"),
        entry("Tennis Court", "Kalpakkam", 12.5063471, 80.1556547, "NESCO Lawn Tennis Court"),
        entry("NESCO Badminton Court", "Kalpakkam", 12.5061362, 80.1572481, "NESCO Indoor Badminton Court"),
        entry("NESCO Basketball Court", "Kalpakkam", 12.5050666, 80.1565902),
        entry("NESCO Ground", "Kalpakkam", 12.5065656, 80.15746, "Football Ground", "Township Football Ground",
            "NESCO Football Ground"),
        entry("Tsunami Memorial Park", "Kalpakkam", 12.5035856, 80.158296, "Tsunami Park"),
        entry("Main Shopping Centre", "Sadras", 12.512535, 80.161623, "Kalpakkam Shopping Centre", "Main Shopping Center", "Township Shopping Centre"),
        entry("State Bank of India", "Kalpakkam", 12.502037, 80.155067, "SBI", "SBI Branch"),
        entry("Township Post Office", "Kalpakkam", 12.5124207, 80.1614181, "Kalpakkam Post Office"),
        entry("AEECCS IndianOil", "Kalpakkam", 12.5124883, 80.1608958, "AEECCS Petrol Station", "Cooperative Society Petrol Station", "Petrol Bunk"),
        entry("NPCIL Guest House", "Kalpakkam", 12.5090469, 80.1557994, "NPCIL Guest Accommodation"),
        entry("Backwater Bridge", "Kalpakkam", 12.510176, 80.160926, "Sadras Pudupattinam Bridge",
            "Sadras Pudupattinam Connecting Bridge", "Sadras Pudupattinam Backwater Bridge"),

        // Nearby landmarks and transport.
        entry("Sadras Bus Stop", "Sadras", 12.5251242, 80.1621649, "Sadras Bus Stand", "DAE Township Gate Bus Stop"),
        entry("Pudupattinam Bus Stand", "Pudupattinam", 12.5034395, 80.1522879, "Pudupattinam Main Bus Stand"),
        entry("Pudupattinam Bus Stop", "Pudupattinam", 12.50365, 80.15098, "Pudupattinam Kalpakkam Bus Stop"),
        entry("Sadras Fort", "Sadras", 12.52567, 80.16363, "Dutch Fort", "Fort Sadras"),
        entry("Sadras Beach", "Sadras", 12.5242019, 80.1654946, "Sadras Dutch Beach", "Sadras Kuppam Beach", approximate = true),
        entry("Kalpakkam Beach", "Kalpakkam", 12.5085873, 80.1618716, "Township Seashore", approximate = true),
        entry("St. Mary's Hospital", "Pudupattinam", 12.50271, 80.151551, "St Marys Hospital", "Saint Mary's Hospital"),
        entry("Pudupattinam Mosque", "Pudupattinam", 12.5028453, 80.1519948, "Pudupattinam Bazaar Mosque"),
        entry("Ekambareswarar Temple", "Sadras", 12.5179628, 80.1606864, "Shri Kamakshi Amman Temple"),
        entry("Malai Mandala Perumal Temple", "Sadras", 12.5223375, 80.1594219, "Malaimandala Perumal Temple", "Girivaradaraja Perumal Temple")
    )

    fun search(query: String): List<PlaceResult> {
        val words = PlaceNames.words(query)
        if (words.sumOf { it.length } < 3 && words.none { it.all(Char::isDigit) }) return emptyList()
        return entries.filter { it.matches(words) }
            .sortedWith(compareByDescending<Entry> { it.exactMatch(words) }.thenBy { it.extraWords(words) })
            .map { it.place }
    }

    fun isTownshipQuery(query: String): Boolean {
        val placeTerms = localities + setOf("nesco", "aeeccs")
        return PlaceNames.words(query).any { term ->
            term.length >= 4 && placeTerms.any { it == term || it.startsWith(term) }
        }
    }

    fun nameAtPin(lat: Double, lon: Double): PlaceResult? {
        if (lat !in 12.49..12.57 || lon !in 80.11..80.17) return null
        return entries.asSequence().filter { it.labelNearbyPin }
            .map { it.place to LocationHelper.distanceMeters(lat, lon, it.place.latitude, it.place.longitude) }
            .filter { (_, distance) -> distance <= 18f }
            .minByOrNull { it.second }?.first
    }
}
