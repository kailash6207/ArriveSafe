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
        // Anupuram residential blocks, quarter blocks and towers from verified public map listings.
        // Pin identified on the map by an Anupuram user.
        entry("Vaigai Block", "Anupuram", 12.562118, 80.123425),
        entry("Narmada Block", "Anupuram", 12.5615154, 80.1242006, "Narmada"),
        entry("Godhavari Block", "Anupuram", 12.5622094, 80.1242904, "Godavari Block", "Godhavari", "Godavari"),
        entry("Saraswathi Block", "Anupuram", 12.5622296, 80.1254332, "Saraswati Block", "Saraswathi", "Saraswati"),
        entry("Rohini Block", "Anupuram", 12.5619449, 80.12672, "Rohini"),
        entry("Bharani Block", "Anupuram", 12.562221, 80.1262787, "Barani Block", "Bharani", "Barani"),
        entry("Swathi Block", "Anupuram", 12.5616283, 80.1275973, "Swathi"),
        entry("Sarayu Block", "Anupuram", 12.5618166, 80.1252581, "Sarayu Building", "Sarayu"),
        entry("Krishna Block", "Anupuram", 12.5624875, 80.1242045, "Krishna"),
        entry("Cauvery Block", "Anupuram", 12.5625312, 80.1234047, "Kaveri Block", "Cauvery", "Kaveri"),
        entry("Yamuna Block", "Anupuram", 12.5627553, 80.125139, "Yamuna", "Jamuna Block", "Jamuna"),
        entry("Palar Block", "Anupuram", 12.562818, 80.123112, "Palar"),
        entry("Ganga Block", "Anupuram", 12.5630008, 80.1238741, "Ganga"),
        entry("Kili Block", "Anupuram", 12.5630953, 80.1221501, "Kili"),
        entry("Kuil Block", "Anupuram", 12.5639423, 80.1224384, "Kuil", "Kuyil Block", "Kuyil"),
        entry("Myna Block", "Anupuram", 12.5635535, 80.1225138, "Myna"),
        entry("Kalidas Block", "Anupuram", 12.5596599, 80.1298338, "Kalidas"),
        entry("Valluvar A Block", "Anupuram", 12.5580272, 80.1291846, "Valluvar A"),
        entry("Valluvar B Block", "Anupuram", 12.5582599, 80.1294899, "Valluvar B"),
        entry("Valluvar C Block", "Anupuram", 12.5580465, 80.129708, "Valluvar C"),
        entry("Valluvar D Block", "Anupuram", 12.5577252, 80.1294027, "Valluvar D"),
        entry("Valluvar E Block", "Anupuram", 12.557461, 80.1294463, "Valluvar E"),
        entry("Thendral Block", "Anupuram", 12.558996, 80.1295793, "Thendral"),
        entry("Kumudham Block", "Anupuram", 12.5651809, 80.1235472, "Kumudam Block", "Kumudham", "Kumudam"),
        entry("Rosaa Block", "Anupuram", 12.5650304, 80.1238956, "Rosaa", "Roja Block", "Roja", "Rosa Block"),
        entry("Kurinji Block", "Anupuram", 12.5658605, 80.1238955, "Kurinji", "Kurinji Apartment"),
        entry("Thamarai Block", "Anupuram", 12.5643655, 80.1232957, "Thamarai"),
        entry("Malligai Block", "Anupuram", 12.5654552, 80.1226759, "Malligai Building", "Malligai"),
        entry("Shenbagam Block", "Anupuram", 12.5654568, 80.1255364, "Shenbagam", "Senbagam Block", "Senbagam"),
        entry("Sampangi Block", "Anupuram", 12.5640491, 80.1248875, "Sampangi", "Sampangi D type Apartment"),
        entry("Samanthi Block", "Anupuram", 12.5644177, 80.125364, "Samanthi Tower", "Samanthi Tower Block", "Samanthi"),
        entry("Amaravathi Block", "Anupuram", 12.5637719, 80.1257882, "Amaravathi Tower", "Amaravathi Tower Block", "Amaravathi"),
        entry("Thamirabarani Block", "Anupuram", 12.5592908, 80.1278421, "Thamirabarani Tower", "Thamirabharani Block",
            "Thamirabharani Tower", "Thamirabarani"),
        entry("Manimutharu Block", "Anupuram", 12.5601806, 80.1279333, "Manimutharu Tower Block", "Manimutharu Tower", "Manimutharu"),
        entry("Chevvanthi Block", "Anupuram", 12.5637339, 80.1312726, "Chevvanthi", "Chevvanthi Tower Building", "Sevvanthi Block"),
        entry("Sembaruthi Block", "Anupuram", 12.5638994, 80.1318372, "Sembaruthi", "Sembaruthi D type Apartment", "Chembaruthi Block"),
        entry("Podhigai Block", "Anupuram", 12.5630825, 80.1323657, "Podhigai", "Pothigai Block", "Podhigai D and E type Apartment"),
        entry("Kalvarayan Block", "Anupuram", 12.5640637, 80.1331952, "Kalvarayan"),
        entry("Mullai Block", "Anupuram", 12.5664498, 80.1243486, "Mullai Apartments", "Mullai Appartment", "Mullai"),
        entry("Tower Block 1", "Anupuram", 12.5600962, 80.1288356, "Tower Block1", "Bhavini Tower Block 1"),
        entry("Tower Block 2", "Anupuram", 12.5596629, 80.1315696, "Bhavini Tower Block 2"),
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

    val mapLabels = entries.filter { it.labelNearbyPin }.map { it.place }

    fun nameAtPin(
        lat: Double, lon: Double,
        distanceMeters: (Double, Double, Double, Double) -> Float = LocationHelper::distanceMeters
    ): PlaceResult? {
        if (lat !in 12.49..12.57 || lon !in 80.11..80.17) return null
        mapLabels.firstOrNull { it.latitude == lat && it.longitude == lon }?.let { return it }
        return mapLabels.asSequence()
            .filter { kotlin.math.abs(lat - it.latitude) < 0.0002 && kotlin.math.abs(lon - it.longitude) < 0.0002 }
            .map { it to distanceMeters(lat, lon, it.latitude, it.longitude) }
            .filter { (_, distance) -> distance <= 18f }
            .minByOrNull { it.second }?.first
    }
}
