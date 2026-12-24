package org.wyrdsekai.hermod.nats;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.wyrdsekai.hermod.OfferState;

import java.io.IOException;

/**
 * The one JSON form. Moments are ISO-8601, keys and signatures base64, states the words people see. A field this
 * version does not know is ignored; it is not covered by the signature, so nothing may depend on it.
 */
final class Json {

    private Json() {}

    static final ObjectMapper MAPPER = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .registerModule(new SimpleModule().addSerializer(OfferState.class, new StateWriter()).addDeserializer(OfferState.class, new StateReader()))
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private static final class StateWriter extends StdSerializer<OfferState> {
        StateWriter() { super(OfferState.class); }
        @Override public void serialize(OfferState s, JsonGenerator g, SerializerProvider p) throws IOException { g.writeString(s.word()); }
    }

    private static final class StateReader extends StdDeserializer<OfferState> {
        StateReader() { super(OfferState.class); }
        @Override public OfferState deserialize(JsonParser p, DeserializationContext c) throws IOException { return OfferState.of(p.getValueAsString("")); }
    }
}
