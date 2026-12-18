package proyecto.dto;

public interface LoginCuentaDTO {
    Integer getCodigo();
    String getCorreo();
    String getPassword();
    String getRol();
    String getNombre();
    Integer getEstado();
    String getNombreEmpresa();
    Long getEmpresaNit();
    String getEmpresaDv();
    Long getEmpresaTelefono();
    Boolean getEsSuperAdmin();
    Boolean getEsAdministradorEmpresa();
}
