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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads the city Hashes and creates the IDX_cities search index used by the IDX_cities*.properties files.
 * Mirrors DataSearchBootstrapMain from https://github.com/owentechnologist/WebRateLimiter
 * Both data sets share one csv layout:
 * city,city_ascii,province_id,province_name,lat,lng,population,density,timezone,ranking,postal,id
 */
public class CityDataLoader {

    public static final String CITY_SEARCH_INDEX = "IDX_cities";
    public static final String CITY_KEY_PREFIX = "city_";
    static final int PIPELINE_BATCH_SIZE = 200;

    public enum CityDataSet {
        // free Canadian cities data set (plus a nod to NY) from https://simplemaps.com/
        // trenton is skipped to match WebRateLimiter
        CANADA("canadacitiesNoQuotes.csv", "trenton"),
        // ~30k US cities built by scripts/make_usacities_csv.py from
        // https://github.com/millbj92/US-Zip-Codes-JSON (MIT License, Copyright (c) 2022 Brandon Miller)
        USA("usacitiesNoQuotes.csv", null);

        final String fileName;
        final String skippedCity;

        CityDataSet(String fileName, String skippedCity){
            this.fileName = fileName;
            this.skippedCity = skippedCity;
        }
    }

    public static void loadCitiesAndCreateIndex(UnifiedJedis jedis, CityDataSet dataSet){
        loadCitiesAsHashes(jedis, dataSet);
        createCitySearchIndex(jedis);
    }

    static void loadCitiesAsHashes(UnifiedJedis jedis, CityDataSet dataSet){
        List<String[]> records = readCsv(dataSet);
        // keys are written in file order, so the last key only exists once a previous load completed
        String lastKey = CITY_KEY_PREFIX + records.get(records.size() - 1)[11];
        if(jedis.exists(lastKey)){
            System.out.println("\n*****\n"+dataSet+" cities already loaded ("+lastKey+" exists) - skipping load\n*****\n");
            return;
        }
        System.out.println("\n*****\nLoading "+records.size()+" "+dataSet+" cities from CSV file: "+dataSet.fileName+"\n*****\n");
        int loaded = 0;
        try (PipelineBase pipeline = jedis.pipelined()) {
            for (String[] record : records) {
                String cityName = record[1];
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
        }
        System.out.println("********** \n"+loaded+" "+dataSet+" Cities loaded\n**********");
    }

    static List<String[]> readCsv(CityDataSet dataSet){
        List<String[]> records = new ArrayList<>();
        InputStream inputStream = CityDataLoader.class.getClassLoader().getResourceAsStream(dataSet.fileName);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            in.readLine(); // header
            String line;
            while ((line = in.readLine()) != null) {
                String[] record = line.strip().split(",");
                if(!record[1].equalsIgnoreCase(dataSet.skippedCity)){
                    records.add(record);
                }
            }
        }catch(IOException ioe){
            ioe.printStackTrace();
            System.exit(1);
        }
        return records;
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
