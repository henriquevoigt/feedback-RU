package br.edu.ufpel.ru.dao;

import br.edu.ufpel.ru.config.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Acesso ao banco para a aba de catraca e avaliações. */
public class ConsumoFeedbackDAO {

    private static final DateTimeFormatter FORMATO_DATA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FORMATO_DATA_HORA_BR = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    public record ComboItem(int id, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** Cadastra um novo usuário e suas especializações (aluno e/ou servidor) em transação. */
    public int inserirUsuario(String nome, String email, String matricula, String siape) throws SQLException {
        String mat = matricula == null ? "" : matricula.trim();
        String siap = siape == null ? "" : siape.trim();
        if (mat.isEmpty() && siap.isEmpty()) {
            throw new SQLException("Informe ao menos a matrícula (Aluno) ou o SIAPE (Servidor).");
        }

        String sqlUsuario = "INSERT INTO usuario (nome, email) VALUES (?, ?) RETURNING id_usuario";
        String sqlAluno = "INSERT INTO aluno (id_usuario, matricula) VALUES (?, ?)";
        String sqlServidor = "INSERT INTO servidor (id_usuario, siape) VALUES (?, ?)";

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int idGerado;
                try (PreparedStatement psUser = conn.prepareStatement(sqlUsuario)) {
                    psUser.setString(1, nome.trim());
                    psUser.setString(2, email.trim());
                    try (ResultSet rs = psUser.executeQuery()) {
                        if (!rs.next()) {
                            throw new SQLException("O PostgreSQL não retornou o ID do usuário criado.");
                        }
                        idGerado = rs.getInt(1);
                    }
                }

                if (!mat.isEmpty()) {
                    try (PreparedStatement psAluno = conn.prepareStatement(sqlAluno)) {
                        psAluno.setInt(1, idGerado);
                        psAluno.setString(2, mat);
                        psAluno.executeUpdate();
                    }
                }

                if (!siap.isEmpty()) {
                    try (PreparedStatement psServidor = conn.prepareStatement(sqlServidor)) {
                        psServidor.setInt(1, idGerado);
                        psServidor.setString(2, siap);
                        psServidor.executeUpdate();
                    }
                }

                conn.commit();
                return idGerado;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    /** Lista usuários com todas as suas especializações (modelo t, c) para o seletor da catraca. */
    public List<ComboItem> listarUsuariosCombo() throws SQLException {
        String sql = """
            SELECT
                u.id_usuario,
                u.nome,
                COALESCE(
                    NULLIF(
                        CONCAT_WS(
                            ' + ',
                            CASE WHEN a.id_usuario IS NOT NULL THEN 'Aluno (mat. ' || a.matricula || ')' END,
                            CASE WHEN s.id_usuario IS NOT NULL THEN 'Servidor (SIAPE ' || s.siape || ')' END,
                            CASE WHEN ad.id_usuario IS NOT NULL THEN 'Nutricionista (CRN ' || ad.crn || ')' END
                        ),
                        ''
                    ),
                    'Usuário'
                ) AS perfil
            FROM usuario AS u
            LEFT JOIN aluno AS a ON a.id_usuario = u.id_usuario
            LEFT JOIN servidor AS s ON s.id_usuario = u.id_usuario
            LEFT JOIN admin AS ad ON ad.id_usuario = u.id_usuario
            ORDER BY u.nome
            """;

        List<ComboItem> itens = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                itens.add(new ComboItem(
                    rs.getInt("id_usuario"),
                    String.format("%s — %s (#%d)", rs.getString("nome"), rs.getString("perfil"), rs.getInt("id_usuario"))
                ));
            }
        }
        return itens;
    }

    /** Lista cardápios para vincular ao registro de entrada. */
    public List<ComboItem> listarCardapiosCombo() throws SQLException {
        String sql = """
            SELECT id_cardapio, data, turno
            FROM cardapio
            ORDER BY data DESC, turno, id_cardapio DESC
            """;

        List<ComboItem> itens = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                itens.add(new ComboItem(
                    rs.getInt("id_cardapio"),
                    String.format(
                        "#%d — %s — %s",
                        rs.getInt("id_cardapio"),
                        rs.getDate("data").toLocalDate().format(FORMATO_DATA_BR),
                        rs.getString("turno")
                    )
                ));
            }
        }
        return itens;
    }

    /** Lista os restaurantes que oferecem um cardápio específico (tabela oferece). */
    public List<ComboItem> listarRestaurantesDoCardapioCombo(int idCardapio) throws SQLException {
        String sql = """
            SELECT r.id_rest, r.nome
            FROM oferece AS o
            JOIN restaurante AS r ON r.id_rest = o.id_rest
            WHERE o.id_cardapio = ?
            ORDER BY r.nome
            """;

        List<ComboItem> itens = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idCardapio);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    itens.add(new ComboItem(
                        rs.getInt("id_rest"),
                        String.format("#%d — %s", rs.getInt("id_rest"), rs.getString("nome"))
                    ));
                }
            }
        }
        return itens;
    }

    /** Registra a passagem pela catraca na unidade do RU escolhida; o horário é preenchido pelo DEFAULT do banco. */
    public int inserirConsumo(int idUsuario, int idCardapio, int idRest) throws SQLException {
        String sql = """
            INSERT INTO consumo (id_usuario, id_cardapio, id_rest)
            VALUES (?, ?, ?)
            RETURNING id_consumo
            """;
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, idUsuario);
            ps.setInt(2, idCardapio);
            ps.setInt(3, idRest);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException("O PostgreSQL não retornou o ID do consumo criado.");
                }
                return rs.getInt("id_consumo");
            }
        }
    }

    /**
     * Retorna cada entrada da catraca (com a unidade exata do RU) e, quando existe, seu feedback.
     * O LEFT JOIN mantém os consumos pendentes visíveis.
     */
    public List<Object[]> listarConsumosComFeedback() throws SQLException {
        String sql = """
            SELECT
                c.id_consumo,
                u.nome AS usuario,
                r.nome AS restaurante,
                ca.data AS data_cardapio,
                ca.turno,
                c.data_hora_entrada,
                f.nota,
                f.comentario,
                CASE WHEN f.id_feedback IS NULL THEN 'Pendente' ELSE 'Avaliado' END AS situacao
            FROM consumo AS c
            JOIN usuario AS u ON u.id_usuario = c.id_usuario
            JOIN cardapio AS ca ON ca.id_cardapio = c.id_cardapio
            JOIN restaurante AS r ON r.id_rest = c.id_rest
            LEFT JOIN feedback AS f ON f.id_consumo = c.id_consumo
            ORDER BY c.data_hora_entrada DESC, c.id_consumo DESC
            """;

        List<Object[]> linhas = new ArrayList<>();
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                linhas.add(new Object[]{
                    rs.getInt("id_consumo"),
                    rs.getString("usuario"),
                    rs.getString("restaurante"),
                    rs.getDate("data_cardapio").toLocalDate().format(FORMATO_DATA_BR),
                    rs.getString("turno"),
                    rs.getTimestamp("data_hora_entrada").toLocalDateTime().format(FORMATO_DATA_HORA_BR),
                    rs.getObject("nota"),
                    rs.getString("comentario"),
                    rs.getString("situacao")
                });
            }
        }
        return linhas;
    }

    /** Insere um feedback novo ou atualiza nota/comentário do consumo escolhido. */
    public void salvarOuAtualizarFeedback(int idConsumo, int nota, String comentario) throws SQLException {
        String sqlAtualizar = "UPDATE feedback SET nota = ?, comentario = ? WHERE id_consumo = ?";
        String sqlInserir = "INSERT INTO feedback (nota, comentario, id_consumo) VALUES (?, ?, ?)";
        String textoComentario = comentario == null ? "" : comentario.trim();

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int atualizados;
                try (PreparedStatement ps = conn.prepareStatement(sqlAtualizar)) {
                    ps.setInt(1, nota);
                    definirComentario(ps, 2, textoComentario);
                    ps.setInt(3, idConsumo);
                    atualizados = ps.executeUpdate();
                }

                if (atualizados == 0) {
                    try (PreparedStatement ps = conn.prepareStatement(sqlInserir)) {
                        ps.setInt(1, nota);
                        definirComentario(ps, 2, textoComentario);
                        ps.setInt(3, idConsumo);
                        ps.executeUpdate();
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    /**
     * Demonstra o gatilho sem persistir um feedback de teste: tenta inserir uma
     * data anterior à catraca e encerra a transação com ROLLBACK.
     */
    public String demonstrarValidacaoDoGatilho(int idConsumo) throws SQLException {
        String sql = """
            INSERT INTO feedback (nota, comentario, data_envio, id_consumo)
            SELECT
                1,
                'Registro temporário de demonstração do gatilho',
                c.data_hora_entrada - INTERVAL '1 second',
                c.id_consumo
            FROM consumo AS c
            WHERE c.id_consumo = ?
            """;

        try (Connection conn = DatabaseConnection.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, idConsumo);
                int inseridos = ps.executeUpdate();
                conn.rollback();
                if (inseridos == 0) {
                    return "Consumo não encontrado; atualize a lista e tente novamente.";
                }
                return "O banco aceitou uma avaliação com data inválida. Confira se 02_triggers.sql foi executado.";
            } catch (SQLException ex) {
                conn.rollback();
                if ("23514".equals(ex.getSQLState())) {
                    return "Gatilho funcionando: o PostgreSQL recusou a avaliação anterior à entrada. Nenhum dado de teste foi salvo.";
                }
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    private void definirComentario(PreparedStatement ps, int indice, String comentario) throws SQLException {
        if (comentario.isBlank()) {
            ps.setNull(indice, Types.VARCHAR);
        } else {
            ps.setString(indice, comentario);
        }
    }
}
