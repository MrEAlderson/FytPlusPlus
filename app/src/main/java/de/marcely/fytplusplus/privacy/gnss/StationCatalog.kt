package de.marcely.fytplusplus.privacy.gnss

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import java.util.Locale

/**
 * Where FYT++ gets broadcast ephemerides from: real-time stations of the IGS and EUREF networks,
 * whose hourly navigation files BKG (Germany's federal agency for cartography and geodesy)
 * publishes openly. A station records what the satellites above it broadcast, so the station
 * nearest to the car gives exactly the satellites the car sees.
 *
 * The list holds stations that published a mixed (all-systems) navigation file every hour when it
 * was made (December 2026). Stations come and go, so every choice falls back to its region and
 * then to BKG's worldwide merged file.
 */
object StationCatalog {
    enum class Region(@param:StringRes private val titleRes: Int) {
        EUROPE(R.string.station_catalog_europe),
        AMERICAS(R.string.station_catalog_americas),
        AFRICA(R.string.station_catalog_africa),
        ASIA(R.string.station_catalog_asia),
        OCEANIA(R.string.station_catalog_oceania);

        val title: String get() = str(titleRes)
    }

    /** One country of the list. Stations as "NETWORK/NAME00ISO", best first. */
    class Country(val iso3: String, val region: Region, val stations: List<String>) {
        val iso2: String? get() = ISO3_TO_ISO2[iso3]

        /** The country's name in the device's language. */
        val displayName: String get() = iso2?.let { Locale("", it).displayCountry }?.takeIf { it.isNotBlank() } ?: iso3

        /** The flag emoji, built from the two-letter code. */
        val flag: String get() = iso2?.uppercase()?.let { code ->
            String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
        } ?: ""
    }

    val COUNTRIES: List<Country> = listOf(
        Country("AND", Region.EUROPE, listOf("EUREF/PCAR00AND")),
        Country("ARG", Region.AMERICAS, listOf("IGS/MGUE00ARG")),
        Country("AUS", Region.OCEANIA, listOf("IGS/NNOR00AUS")),
        Country("AUT", Region.EUROPE, listOf("EUREF/LINZ00AUT")),
        Country("BEL", Region.EUROPE, listOf("IGS/BRUX00BEL", "EUREF/DENT00BEL", "EUREF/DOUR00BEL", "EUREF/WARE00BEL")),
        Country("BES", Region.AMERICAS, listOf("IGS/SABY00BES", "IGS/SEUS00BES")),
        Country("CAN", Region.AMERICAS, listOf("IGS/STJ300CAN", "IGS/YEL200CAN")),
        Country("CHE", Region.EUROPE, listOf("IGS/ZIM200CHE", "IGS/ZIM300CHE", "IGS/ZIMM00CHE")),
        Country("CYP", Region.EUROPE, listOf("EUREF/ASGA00CYP", "IGS/NICO00CYP")),
        Country("DEU", Region.EUROPE, listOf("IGS/WTZR00DEU", "IGS/PTBB00DEU", "IGS/BRMG00DEU", "EUREF/KARL00DEU")),
        Country("DJI", Region.AFRICA, listOf("IGS/DJIG00DJI")),
        Country("DNK", Region.EUROPE, listOf("EUREF/BUDD00DNK", "EUREF/BUDP00DNK", "EUREF/SUL500DNK", "EUREF/SULD00DNK")),
        Country("ESP", Region.EUROPE, listOf("IGS/YEBE00ESP", "EUREF/VALE00ESP", "EUREF/MALA00ESP", "IGS/VILL00ESP")),
        Country("EST", Region.EUROPE, listOf("EUREF/KURE00EST", "EUREF/SUR400EST", "EUREF/TOR300EST")),
        Country("FIN", Region.EUROPE, listOf("IGS/METG00FIN", "IGS/SOD300FIN", "EUREF/VAA200FIN", "EUREF/KEV200FIN")),
        Country("FRA", Region.EUROPE, listOf("IGS/BRST00FRA", "EUREF/MAN200FRA", "IGS/TLSG00FRA")),
        Country("FRO", Region.EUROPE, listOf("EUREF/ARGI00FRO")),
        Country("GAB", Region.AFRICA, listOf("IGS/NKLG00GAB")),
        Country("GBR", Region.EUROPE, listOf("IGS/HERS00GBR")),
        Country("GRC", Region.EUROPE, listOf("IGS/DYNG00GRC", "IGS/GVDG00GRC", "EUREF/TUC200GRC")),
        Country("GRL", Region.AMERICAS, listOf("IGS/KLSQ00GRL", "IGS/QAQ100GRL", "IGS/SCOR00GRL", "IGS/THU200GRL")),
        Country("GUF", Region.AMERICAS, listOf("IGS/KOUG00GUF", "IGS/KOUR00GUF")),
        Country("HUN", Region.EUROPE, listOf("EUREF/BUTE00HUN")),
        Country("IND", Region.ASIA, listOf("IGS/GDKG00IND")),
        Country("ISL", Region.EUROPE, listOf("IGS/HOFN00ISL", "IGS/REYK00ISL")),
        Country("ITA", Region.EUROPE, listOf("IGS/MATE00ITA", "IGS/MEDI00ITA", "IGS/GENO00ITA", "EUREF/UCAG00ITA")),
        Country("KEN", Region.AFRICA, listOf("IGS/MAL200KEN")),
        Country("KOR", Region.ASIA, listOf("IGS/GAMG00KOR")),
        Country("LVA", Region.EUROPE, listOf("IGS/RIGA00LVA")),
        Country("MKD", Region.EUROPE, listOf("IGS/ORID00MKD")),
        Country("MTQ", Region.AMERICAS, listOf("IGS/LMMF00MTQ")),
        Country("NCL", Region.OCEANIA, listOf("IGS/NRMG00NCL")),
        Country("NLD", Region.EUROPE, listOf("EUREF/DELF00NLD", "IGS/WSRT00NLD", "IGS/KOS100NLD", "EUREF/TERS00NLD")),
        Country("PER", Region.AMERICAS, listOf("IGS/AREG00PER")),
        Country("POL", Region.EUROPE, listOf("IGS/JOZ200POL", "IGS/JOZE00POL", "EUREF/KRA100POL")),
        Country("PRT", Region.EUROPE, listOf("IGS/RAEG00PRT")),
        Country("PYF", Region.OCEANIA, listOf("IGS/THTG00PYF")),
        Country("ROU", Region.EUROPE, listOf("IGS/BUCU00ROU")),
        Country("SPM", Region.AMERICAS, listOf("IGS/STPM00SPM")),
        Country("SVK", Region.EUROPE, listOf("EUREF/BBYS00SVK", "EUREF/DVCN00SVK", "IGS/GANP00SVK", "EUREF/MOP200SVK")),
        Country("SVN", Region.EUROPE, listOf("EUREF/ARA200SVN", "EUREF/KDA200SVN", "EUREF/PZA200SVN")),
        Country("SWE", Region.EUROPE, listOf("IGS/ONSA00SWE", "IGS/SPT000SWE", "IGS/VIS000SWE", "IGS/KIRU00SWE")),
        Country("SYC", Region.AFRICA, listOf("IGS/SEYG00SYC")),
        Country("TUR", Region.EUROPE, listOf("IGS/ISTA00TUR")),
        Country("UKR", Region.EUROPE, listOf("IGS/UZHL00UKR")),
        Country("UZB", Region.ASIA, listOf("IGS/KITG00UZB")),
        Country("ZAF", Region.AFRICA, listOf("IGS/HARB00ZAF")),
    )

    /** The merged file of all stations worldwide; large late in the day, so the last resort. */
    const val WORLDWIDE = "WORLD"

    fun byIso3(iso3: String): Country? = COUNTRIES.firstOrNull { it.iso3 == iso3 }

    /**
     * The stations to try for [iso3], best first: the country's own, then one of each other
     * country of the same region. The worldwide file comes after these and isn't listed.
     */
    fun stationsFor(iso3: String): List<String> {
        val country = byIso3(iso3) ?: return emptyList()
        val neighbours = COUNTRIES.filter { it.region == country.region && it !== country }.map { it.stations.first() }
        return (country.stations + neighbours).take(country.stations.size + 4)
    }

    /**
     * The country to use when the user hasn't picked one: the device's country if it has a
     * station, else the main country of the time zone's region.
     */
    fun defaultFor(countryIso2: String?, timeZoneId: String?): Country {
        val iso2 = countryIso2?.uppercase()
        COUNTRIES.firstOrNull { it.iso2 != null && it.iso2 == iso2 }?.let { return it }
        val zone = timeZoneId.orEmpty()
        val iso3 = when {
            zone.startsWith("America/Argentina") || zone.startsWith("America/Sao_Paulo") ||
                zone.startsWith("America/Santiago") || zone.startsWith("America/Montevideo") -> "ARG"
            zone.startsWith("America/Lima") || zone.startsWith("America/Bogota") || zone.startsWith("America/Caracas") -> "PER"
            zone.startsWith("America/") || zone.startsWith("Canada/") || zone.startsWith("US/") -> "CAN"
            zone.startsWith("Africa/Johannesburg") || zone.startsWith("Africa/Maputo") || zone.startsWith("Africa/Harare") -> "ZAF"
            zone.startsWith("Africa/") || zone.startsWith("Indian/") -> "KEN"
            zone.startsWith("Asia/Kolkata") || zone.startsWith("Asia/Calcutta") || zone.startsWith("Asia/Dhaka") -> "IND"
            zone.startsWith("Asia/Tashkent") || zone.startsWith("Asia/Almaty") || zone.startsWith("Asia/Dubai") -> "UZB"
            zone.startsWith("Asia/") -> "KOR"
            zone.startsWith("Australia/") || zone.startsWith("Pacific/Auckland") -> "AUS"
            zone.startsWith("Pacific/") -> "NCL"
            else -> "DEU"
        }
        return byIso3(iso3)!!
    }

    private val ISO3_TO_ISO2: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy { iso2 ->
            try {
                Locale("", iso2).isO3Country
            } catch (_: Exception) {
                ""
            }
        }
    }
}
