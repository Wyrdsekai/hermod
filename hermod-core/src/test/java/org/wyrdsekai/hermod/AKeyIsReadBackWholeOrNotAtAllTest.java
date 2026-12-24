package org.wyrdsekai.hermod;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AKeyIsReadBackWholeOrNotAtAllTest {

    @Test
    void both_halves_must_belong_together() {
        var a = SigningKey.generate();
        var b = SigningKey.generate();
        assertThat(SigningKey.of(a.publicKey(), a.privateKey()).id()).isEqualTo(a.id());
        assertThatThrownBy(() -> SigningKey.of(a.publicKey(), b.privateKey())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SigningKey.of(new byte[44], a.privateKey())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void one_key_has_one_fingerprint() {
        var spki = SigningKey.generate().publicKey();
        assertThat(Keys.isKey(spki)).isTrue();
        assertThat(Keys.isKey(Arrays.copyOf(spki, 45))).as("a byte more").isFalse();
        assertThatThrownBy(() -> Keys.idOf(Arrays.copyOf(spki, 45))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void printing_a_key_does_not_give_it_away() {
        var k = SigningKey.generate();
        assertThat(k.toString()).isEqualTo("SigningKey[" + k.id() + "]");
    }

    /** Found in review: with one of these as its key, a machine could be signed for by anybody. */
    @Test
    void a_point_of_small_order_is_no_key() throws Exception {
        var forged = new byte[64];
        forged[0] = 1; // R is the identity and S is zero: the same for every message
        for (var height : new String[]{
                "0100000000000000000000000000000000000000000000000000000000000000", "0000000000000000000000000000000000000000000000000000000000000000",
                "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f", "26e8958fc2b227b045c3f489f2ef98f0d5dfac05d3c63339b13802886d53fc05",
                "c7176a703d4dd84fba3c0b760d10670f2a2053fa2c39ccc64ec7fd7792ac037a", "edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
                "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f", "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f"}) {
            for (int sign : new int[]{0, 0x80}) {
                var spki = Arrays.copyOf(SigningKey.generate().publicKey(), 44);
                var point = java.util.HexFormat.of().parseHex(height);
                point[31] |= (byte) sign;
                System.arraycopy(point, 0, spki, 12, 32);
                assertThat(Keys.isKey(spki)).as(height + " " + sign).isFalse();
                assertThat(Keys.verify(spki, new byte[]{1}, forged)).isFalse();
            }
        }
        for (int i = 0; i < 200; i++) assertThat(Keys.isKey(SigningKey.generate().publicKey())).isTrue();
    }
}
