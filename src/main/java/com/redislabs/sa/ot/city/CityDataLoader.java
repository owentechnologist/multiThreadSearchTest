package com.redislabs.sa.ot.city;

import redis.clients.jedis.PipelineBase;
import redis.clients.jedis.UnifiedJedis;
import redis.clients.jedis.exceptions.JedisDataException;
import redis.clients.jedis.search.IndexDefinition;
import redis.clients.jedis.search.IndexOptions;
import redis.clients.jedis.search.Schema;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads the city Hashes and creates the IDX_cities search index used by the CitySearch*.properties files.
 * Mirrors DataSearchBootstrapMain from https://github.com/owentechnologist/WebRateLimiter
 * City data is the free Canadian cities data set (plus a nod to NY) from https://simplemaps.com/
 */
public class CityDataLoader {

    public static final String CITY_SEARCH_INDEX = "IDX_cities";
    public static final String CITY_KEY_PREFIX = "city_";
    static final String CITY_DATA_FILE_NAME = "canadacitiesNoQuotes.csv";
    // number of cities in the csv file once trenton is skipped
    static final int EXPECTED_CITY_COUNT = 1739;
    static final int PIPELINE_BATCH_SIZE = 200;

    public static void loadCitiesAndCreateIndex(UnifiedJedis jedis){
        loadCitiesAsHashes(jedis);
        createCitySearchIndex(jedis);
    }

    static void loadCitiesAsHashes(UnifiedJedis jedis){
        long indexSize = 0;
        try {
            indexSize = jedis.ftSearch(CITY_SEARCH_INDEX, "*").getTotalResults();
        }catch(JedisDataException jde){
            // index does not exist yet
        }
        if(indexSize >= EXPECTED_CITY_COUNT){
            System.out.println("\n*****\n"+CITY_SEARCH_INDEX+" already holds "+indexSize+" cities - skipping load\n*****\n");
            return;
        }
        System.out.println("\n*****\nLoading cities from CSV file: "+CITY_DATA_FILE_NAME+"\n*****\n");
        int loaded = 0;
        InputStream inputStream = CityDataLoader.class.getClassLoader().getResourceAsStream(CITY_DATA_FILE_NAME);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
             PipelineBase pipeline = jedis.pipelined()) {
            in.readLine(); // header: city,city_ascii,province_id,province_name,lat,lng,population,density,timezone,ranking,postal,id
            String line;
            while ((line = in.readLine()) != null) {
                String[] record = line.strip().split(",");
                String cityName = record[1];
                if(cityName.equalsIgnoreCase("trenton")){
                    continue;
                }
                Map<String, String> map = new HashMap<>();
                map.put("city", cityName);
                map.put("name_length", cityName.length() + "");
                map.put("state_or_province", record[2]);
                map.put("geopoint", record[5] + "," + record[4]); // lng,lat
                String zipPostalCodes = "";
                for (String cd : record[10].split(" ")) {
                    zipPostalCodes += cd + " , ";
                }
                map.put("zip_codes_or_postal_codes", zipPostalCodes);
                pipeline.hset(CITY_KEY_PREFIX + record[11], map);
                loaded++;
                if(loaded % PIPELINE_BATCH_SIZE == 0){
                    pipeline.sync();
                }
            }
            pipeline.sync(); // the final partial batch
        }catch(IOException ioe){
            ioe.printStackTrace();
            System.exit(1);
        }
        System.out.println("********** \n"+loaded+" Cities loaded\n**********");
    }

    static void createCitySearchIndex(UnifiedJedis jedis){
        Schema sc = new Schema()
                .addField(new Schema.TextField("city", 5.0, false, false, false, "dm:en"))
                .addTextField("state_or_province", 1.0)
                .addTextField("zip_codes_or_postal_codes",10.0)
                .addGeoField("geopoint")
                .addSortableNumericField("name_length");
        IndexDefinition def = new IndexDefinition()
                .setPrefixes(new String[] {CITY_KEY_PREFIX});
        try {
            jedis.ftCreate(CITY_SEARCH_INDEX, IndexOptions.defaultOptions().setDefinition(def), sc);
            System.out.println(CITY_SEARCH_INDEX+" index created");
        }catch(JedisDataException jde){
            System.out.println(jde.getMessage()); // most likely: Index already exists
        }
    }
}
